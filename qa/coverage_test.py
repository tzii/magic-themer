#!/usr/bin/env python3
"""
On-device icon coverage test for Magic Themer on HONOR MagicOS.

Captures Home + App Drawer screenshots and UIAutomator view trees on cover and/or
unfolded inner displays, locates every rendered app icon, matches each on-screen
icon against the exported PNGs in the applied .hnt/.hwt theme, and produces:
  - Per-display coverage % (matched / visible mapped apps)
  - Explicit list of apps HONOR ignored
  - Visual contact sheet PNG for human verification of every icon

Usage:
  python qa/coverage_test.py capture --serial <id> --display cover --out-dir <dir> --home-pages 3 --drawer-pages 8
  python qa/coverage_test.py analyze --capture-dir <dir> --hnt <theme.hnt> --activities <v5_launcher_activities.txt> [--json out.json]

Notes:
  - Always pass --activities (installed launcher packages from `pm query-activities`) so
    reference matching is scoped to installed apps; without it, large themes are slow and
    an ignored app's stock icon can accidentally match an unrelated catalog icon.
  - Treat the generated `coverage_contact_sheet.png` as the visual source of truth.
"""

from __future__ import annotations

import argparse
import io
import json
import math
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
import zipfile
from dataclasses import asdict, dataclass
from pathlib import Path

from PIL import Image, ImageDraw

BOUNDS_RE = re.compile(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]")
PNG_SIG = b"\x89PNG\r\n\x1a\n"
VEC_SIZE = 24


@dataclass
class IconObservation:
    screen_file: str
    surface: str  # "home" or "drawer"
    label: str
    is_dynamic: bool
    bounds: tuple[int, int, int, int]
    matched_package: str | None = None
    best_candidate_package: str | None = None
    ncc_score: float = 0.0
    mae_score: float = 0.0
    combined_score: float = 0.0
    status: str = "IGNORED_OR_UNMATCHED"  # MATCHED, DYNAMIC_CALENDAR, IGNORED_OR_UNMATCHED


def adb(serial: str, *args: str, check: bool = True) -> subprocess.CompletedProcess[str]:
    return subprocess.run(["adb", "-s", serial, *args], capture_output=True, text=True, check=check)


def adb_bytes(serial: str, *args: str) -> bytes:
    res = subprocess.run(["adb", "-s", serial, *args], capture_output=True, check=True)
    return res.stdout


def grab_screen_and_xml(serial: str, out_dir: Path, tag: str) -> tuple[Path, Path]:
    png_path = out_dir / f"{tag}.png"
    xml_path = out_dir / f"{tag}.xml"
    png_data = adb_bytes(serial, "exec-out", "screencap", "-p")
    idx = png_data.find(PNG_SIG)
    if idx > 0:
        png_data = png_data[idx:]
    png_path.write_bytes(png_data)
    dump = adb(serial, "shell", "uiautomator dump /sdcard/mt_ui_dump.xml", check=False)
    xml_res = adb(serial, "shell", "cat /sdcard/mt_ui_dump.xml", check=False)
    adb(serial, "shell", "rm -f /sdcard/mt_ui_dump.xml", check=False)
    xml_text = xml_res.stdout
    if dump.returncode != 0 or not xml_text.lstrip().startswith("<"):
        raise RuntimeError(
            f"uiautomator dump failed for {tag} (rc={dump.returncode}): "
            f"{(dump.stdout + ' ' + dump.stderr).strip()}"
        )
    xml_path.write_text(xml_text, encoding="utf-8")
    return png_path, xml_path


def get_screen_size(serial: str) -> tuple[int, int]:
    out = adb(serial, "shell", "wm size").stdout
    matches = re.findall(r"(\d+)x(\d+)", out)
    if matches:
        w, h = matches[-1]
        return int(w), int(h)
    return 1060, 2376


def cmd_capture(args: argparse.Namespace) -> int:
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    w, h = get_screen_size(args.serial)
    print(f"Capturing display '{args.display}' ({w}x{h}) into {out_dir}", flush=True)

    # Collapse notification shade & go to Home screen page 0
    adb(args.serial, "shell", "cmd statusbar collapse", check=False)
    adb(args.serial, "shell", "input keyevent KEYCODE_HOME")
    time.sleep(0.8)
    adb(args.serial, "shell", "input keyevent KEYCODE_HOME")
    time.sleep(1.0)

    for p in range(args.home_pages):
        tag = f"{args.display}_home_{p}"
        grab_screen_and_xml(args.serial, out_dir, tag)
        print(f"  Captured {tag}", flush=True)
        if p + 1 < args.home_pages:
            adb(args.serial, "shell", f"input swipe {int(w * 0.85)} {int(h * 0.5)} {int(w * 0.15)} {int(h * 0.5)} 300")
            time.sleep(1.2)

    # Return to main home screen, swipe up to open App Drawer
    adb(args.serial, "shell", "input keyevent KEYCODE_HOME")
    time.sleep(1.0)
    if args.drawer_pages > 0:
        adb(args.serial, "shell", f"input swipe {int(w * 0.5)} {int(h * 0.78)} {int(w * 0.5)} {int(h * 0.25)} 350")
        time.sleep(1.5)
        for p in range(args.drawer_pages):
            tag = f"{args.display}_drawer_{p}"
            grab_screen_and_xml(args.serial, out_dir, tag)
            print(f"  Captured {tag}", flush=True)
            if p + 1 < args.drawer_pages:
                # Slow controlled drag (800ms) avoids fling inertia so screencap and uiautomator align to the pixel
                adb(args.serial, "shell", f"input swipe {int(w * 0.5)} {int(h * 0.78)} {int(w * 0.5)} {int(h * 0.24)} 800")
                time.sleep(1.5)
        adb(args.serial, "shell", "input keyevent KEYCODE_HOME")
        time.sleep(0.5)

    meta = {"display": args.display, "width": w, "height": h, "home_pages": args.home_pages, "drawer_pages": args.drawer_pages}
    (out_dir / f"{args.display}_meta.json").write_text(json.dumps(meta, indent=2), encoding="utf-8")
    print("Capture complete.", flush=True)
    return 0


def parse_launcher_nodes(xml_path: Path, screen_w: int, screen_h: int, surface: str) -> list[tuple[str, bool, tuple[int, int, int, int]]]:
    text = xml_path.read_text(encoding="utf-8", errors="replace").strip()
    if not text.startswith("<"):
        return []
    root = ET.fromstring(text)
    found: list[tuple[str, bool, tuple[int, int, int, int]]] = []
    seen_bounds: set[tuple[int, int, int, int]] = set()
    for node in root.iter("node"):
        pkg = node.attrib.get("package", "")
        if pkg != "com.hihonor.android.launcher":
            continue
        cls = node.attrib.get("class", "")
        if "TextView" not in cls and "Icon" not in cls:
            continue
        res_id = node.attrib.get("resource-id", "")
        if any(skip in res_id.lower() for skip in ("search", "indicator", "widget", "folder", "index_bar", "title", "header")):
            continue
        label = (node.attrib.get("text") or "").strip()
        if not label:
            # Dock icons on Home may only set content-desc
            cd = (node.attrib.get("content-desc") or "").strip()
            if cd and not cd.lower().startswith("folder") and "widget" not in cd.lower():
                label = cd.split(",")[0].strip()
        if not label or len(label) > 60:
            continue
        # Strip notification badge suffix like ", 1 notification"
        label = re.sub(r",\s*\d+\s+notifications?.*$", "", label, flags=re.IGNORECASE).strip()
        if label.upper() in ("SUGGESTIONS", "ALL", "SEARCH APPS"):
            continue
        m = BOUNDS_RE.match(node.attrib.get("bounds", ""))
        if not m:
            continue
        x1, y1, x2, y2 = map(int, m.groups())
        bw, bh = x2 - x1, y2 - y1
        # Filter out clipped top/bottom partial icons and non-icon labels
        if surface == "drawer":
            if res_id and "drawer_icon" not in res_id:
                continue
            if bw < 150 or bh < 220 or y1 < int(screen_h * 0.10) or y2 > int(screen_h * 0.96):
                continue
        else:
            if bw < 120 or bh < 140 or bw > int(screen_w * 0.32) or bh > int(screen_h * 0.25):
                continue
            if y1 < int(screen_h * 0.04) or y2 > screen_h:
                continue
        key = (x1, y1, x2, y2)
        if key in seen_bounds:
            continue
        seen_bounds.add(key)
        is_dynamic = "dynamic" in res_id.lower()
        found.append((label, is_dynamic, key))
    return found


def img_pixels(img: Image.Image) -> list[tuple[int, ...]]:
    if hasattr(img, "get_flattened_data"):
        return list(img.get_flattened_data())
    return list(img.getdata())


def extract_icon_crop(screen: Image.Image, bounds: tuple[int, int, int, int], surface: str, top_frac: float, side_frac: float) -> Image.Image:
    x1, y1, x2, y2 = bounds
    bw, bh = x2 - x1, y2 - y1
    # Unfolded foldable drawers widen the cell horizontally (e.g. 342x321 vs 235x320)
    # while keeping the rendered icon size proportional to cell height.
    effective_w = min(bw, int(bh * (0.76 if surface == "drawer" else 0.88)))
    side = int(effective_w * side_frac)
    cx = (x1 + x2) // 2
    top = y1 + int(bh * top_frac)
    left = max(0, cx - side // 2)
    right = min(screen.width, left + side)
    bottom = min(screen.height, top + side)
    return screen.crop((left, top, right, bottom)).convert("RGB")


def crop_to_rgb_flat(crop: Image.Image) -> list[float]:
    small = crop.resize((VEC_SIZE, VEC_SIZE), Image.Resampling.BILINEAR)
    out: list[float] = []
    for r, g, b in img_pixels(small):
        out.extend((float(r), float(g), float(b)))
    return out


class RefIcon:
    __slots__ = ("key", "image", "indices", "ref_vals", "ref_centered", "ref_norm")

    def __init__(self, key: str, rgba: Image.Image) -> None:
        self.key = key
        self.image = rgba
        small = rgba.resize((VEC_SIZE, VEC_SIZE), Image.Resampling.BILINEAR)
        px = img_pixels(small)
        indices: list[int] = []
        vals: list[float] = []
        for idx, (r, g, b, a) in enumerate(px):
            if a >= 128:
                base = idx * 3
                indices.extend((base, base + 1, base + 2))
                vals.extend((float(r), float(g), float(b)))
        self.indices = indices
        self.ref_vals = vals
        n = len(vals)
        if n > 0:
            mean = sum(vals) / n
            centered = [v - mean for v in vals]
            self.ref_centered = centered
            self.ref_norm = math.sqrt(sum(v * v for v in centered))
        else:
            self.ref_centered = []
            self.ref_norm = 0.0

    def score(self, crop_flat: list[float]) -> tuple[float, float]:
        """Returns (ncc, similarity_from_mae) over opaque pixels of this reference icon."""
        n = len(self.indices)
        if n < 30 or self.ref_norm < 1e-6:
            return 0.0, 0.0
        c_vals = [crop_flat[i] for i in self.indices]
        mean_c = sum(c_vals) / n
        num = 0.0
        den_c = 0.0
        abs_diff = 0.0
        rc = self.ref_centered
        rv = self.ref_vals
        for k in range(n):
            cv = c_vals[k]
            dc = cv - mean_c
            num += dc * rc[k]
            den_c += dc * dc
            abs_diff += abs(cv - rv[k])
        denom = math.sqrt(den_c) * self.ref_norm
        ncc = (num / denom) if denom > 1e-6 else 0.0
        mae_sim = max(0.0, 1.0 - (abs_diff / n) / 128.0)
        return ncc, mae_sim


def load_hnt_icons(hnt_path: Path, allowed_pkgs: set[str] | None = None) -> dict[str, RefIcon]:
    refs: dict[str, RefIcon] = {}
    with zipfile.ZipFile(hnt_path, "r") as outer:
        with zipfile.ZipFile(io.BytesIO(outer.read("icons")), "r") as inner:
            for name in inner.namelist():
                if not name.endswith(".png"):
                    continue
                if name in (
                    "dynamic_icons/com.android.calendar/ic_calendar_background.png",
                    "dynamic_icons/com.android.calendar/calendar_background.png",
                ):
                    img = Image.open(io.BytesIO(inner.read(name))).convert("RGBA")
                    refs["dynamic:calendar"] = RefIcon("dynamic:calendar", img)
                    continue
                m_cal = re.match(r"^dynamic_icons/com\.android\.calendar/calendar([1-9]|[12]\d|3[01])\.png$", name)
                if m_cal:
                    img = Image.open(io.BytesIO(inner.read(name))).convert("RGBA")
                    key = f"dynamic:calendar:{m_cal.group(1)}"
                    refs[key] = RefIcon(key, img)
                    continue
                if "/" in name:
                    continue
                pkg = name[:-4]
                if pkg.startswith("icon_"):
                    continue
                if allowed_pkgs is not None and pkg not in allowed_pkgs:
                    continue
                img = Image.open(io.BytesIO(inner.read(name))).convert("RGBA")
                refs[pkg] = RefIcon(pkg, img)
    return refs


def parse_activities_file(path: Path) -> set[str]:
    txt = path.read_text(encoding="utf-8", errors="replace")
    return set(re.findall(r"^\s+packageName=(\S+)", txt, re.M))


def build_contact_sheet(rows: list[tuple[IconObservation, Image.Image, Image.Image | None]], out_path: Path) -> None:
    if not rows:
        return
    cols = 4
    cell_w, cell_h = 360, 96
    n_rows = math.ceil(len(rows) / cols)
    sheet = Image.new("RGB", (cols * cell_w, n_rows * cell_h), (22, 23, 27))
    draw = ImageDraw.Draw(sheet)
    for idx, (obs, crop, ref_img) in enumerate(rows):
        r, c = divmod(idx, cols)
        x0, y0 = c * cell_w, r * cell_h
        if obs.status == "MATCHED":
            border_col = (56, 176, 86)
        elif obs.status == "DYNAMIC_CALENDAR":
            border_col = (70, 150, 235)
        else:
            border_col = (218, 74, 74)
        draw.rectangle((x0 + 2, y0 + 2, x0 + cell_w - 3, y0 + cell_h - 3), outline=border_col, width=2)
        sheet.paste(crop.resize((72, 72), Image.Resampling.BILINEAR), (x0 + 10, y0 + 12))
        if ref_img is not None:
            bg = Image.new("RGBA", (72, 72), (38, 40, 48, 255))
            bg.alpha_composite(ref_img.resize((72, 72), Image.Resampling.BILINEAR))
            sheet.paste(bg.convert("RGB"), (x0 + 90, y0 + 12))
        tx = x0 + 170
        draw.text((tx, y0 + 10), obs.label[:24], fill=(240, 240, 245))
        draw.text((tx, y0 + 28), f"{obs.status[:16]} ({obs.combined_score:.2f})", fill=border_col)
        draw.text((tx, y0 + 46), (obs.matched_package or obs.best_candidate_package or "")[:26], fill=(180, 180, 195))
        draw.text((tx, y0 + 64), f"ncc={obs.ncc_score:.2f} mae={obs.mae_score:.2f} [{obs.surface}]", fill=(150, 150, 165))
    sheet.save(out_path)


def cmd_analyze(args: argparse.Namespace) -> int:
    cap_dir = Path(args.capture_dir)
    hnt_path = Path(args.hnt)
    installed_pkgs = parse_activities_file(Path(args.activities)) if args.activities else None
    refs = load_hnt_icons(hnt_path, allowed_pkgs=installed_pkgs)
    ref_list = list(refs.values())
    print(f"Loaded {len(refs)} candidate exported PNGs from {hnt_path.name}", flush=True)

    # Calibrated crop presets per surface (handles both cover and unfolded inner grids cleanly)
    drawer_presets = [(0.16, 0.68), (0.13, 0.66), (0.19, 0.70)]
    home_presets = [(0.08, 0.62), (0.06, 0.68), (0.12, 0.62)]

    best_by_key: dict[str, tuple[IconObservation, Image.Image, Image.Image | None]] = {}

    for xml_path in sorted(cap_dir.glob("*.xml")):
        png_path = xml_path.with_suffix(".png")
        if not png_path.exists():
            continue
        surface = "home" if "_home_" in xml_path.stem else "drawer"
        screen = Image.open(png_path).convert("RGB")
        sw, sh = screen.size
        nodes = parse_launcher_nodes(xml_path, sw, sh, surface)
        presets = drawer_presets if surface == "drawer" else home_presets

        for label, is_dynamic, bounds in nodes:
            best_pkg: str | None = None
            best_ncc = -1.0
            best_mae = 0.0
            best_comb = -1.0
            best_crop: Image.Image | None = None

            for top_f, side_f in presets:
                crop = extract_icon_crop(screen, bounds, surface, top_f, side_f)
                c_flat = crop_to_rgb_flat(crop)
                for ref in ref_list:
                    ncc, mae = ref.score(c_flat)
                    comb = 0.60 * max(0.0, ncc) + 0.40 * mae
                    if comb > best_comb:
                        best_comb = comb
                        best_ncc = ncc
                        best_mae = mae
                        best_pkg = ref.key
                        best_crop = crop

            if is_dynamic and "dynamic:calendar" in refs:
                # Dynamic calendar overlays live day text on top of calendar_background.png, lowering NCC slightly
                dyn_ok = best_ncc >= 0.55 and best_mae >= 0.55
                status = "DYNAMIC_CALENDAR" if dyn_ok else "IGNORED_OR_UNMATCHED"
            else:
                matched = best_ncc >= args.ncc_threshold and best_mae >= args.mae_threshold and best_comb >= args.score_threshold
                status = "MATCHED" if matched else "IGNORED_OR_UNMATCHED"

            obs = IconObservation(
                screen_file=png_path.name,
                surface=surface,
                label=label,
                is_dynamic=is_dynamic,
                bounds=bounds,
                matched_package=best_pkg if status != "IGNORED_OR_UNMATCHED" else None,
                best_candidate_package=best_pkg,
                ncc_score=round(best_ncc, 3),
                mae_score=round(best_mae, 3),
                combined_score=round(best_comb, 3),
                status=status,
            )
            # Distinguish static vs dynamic icons that share the same label (e.g., Google Calendar vs HONOR Calendar)
            dedup_key = f"{label}|{'dyn' if is_dynamic else 'static'}"
            prev = best_by_key.get(dedup_key)
            if prev is None or obs.combined_score > prev[0].combined_score:
                best_by_key[dedup_key] = (obs, best_crop or extract_icon_crop(screen, bounds, surface, presets[0][0], presets[0][1]), refs[best_pkg].image if best_pkg else None)

    rows = sorted(best_by_key.values(), key=lambda r: (r[0].status == "IGNORED_OR_UNMATCHED", -r[0].combined_score, r[0].label))
    unique_obs = [r[0] for r in rows]
    matched_count = sum(1 for o in unique_obs if o.status in ("MATCHED", "DYNAMIC_CALENDAR"))
    total_count = len(unique_obs)
    pct = (100.0 * matched_count / total_count) if total_count else 0.0

    print(f"\n=== COVERAGE SUMMARY ({cap_dir.name}) ===", flush=True)
    print(f"Unique visible launcher icons: {total_count}", flush=True)
    print(f"Matched exported .hnt PNGs:    {matched_count}/{total_count} ({pct:.1f}%)", flush=True)
    unmatched = [o for o in unique_obs if o.status == "IGNORED_OR_UNMATCHED"]
    print(f"Unmatched / Ignored by HONOR:  {len(unmatched)}", flush=True)
    for o in unmatched:
        print(
            f"  - {o.label:28s} | surface={o.surface:6s} | dyn={str(o.is_dynamic):5s} | "
            f"best={o.best_candidate_package} (ncc={o.ncc_score:.2f}, mae={o.mae_score:.2f}, comb={o.combined_score:.2f})",
            flush=True,
        )

    sheet_path = cap_dir / "coverage_contact_sheet.png"
    build_contact_sheet(rows, sheet_path)
    print(f"Saved visual contact sheet:    {sheet_path}", flush=True)

    if args.json_out:
        out = Path(args.json_out)
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_text(
            json.dumps(
                {
                    "capture_dir": str(cap_dir),
                    "hnt": str(hnt_path),
                    "unique_visible": total_count,
                    "matched": matched_count,
                    "coverage_pct": round(pct, 2),
                    "unmatched": [asdict(o) for o in unmatched],
                    "all_unique": [asdict(o) for o in unique_obs],
                },
                indent=2,
            ),
            encoding="utf-8",
        )
        print(f"Wrote JSON report:             {out}", flush=True)
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="Magic Themer on-device icon coverage test.")
    sub = parser.add_subparsers(dest="cmd", required=True)

    cap = sub.add_parser("capture", help="Capture Home + App Drawer screenshots and UI XMLs.")
    cap.add_argument("--serial", required=True)
    cap.add_argument("--display", required=True, choices=["cover", "inner", "cover_post_reboot", "inner_post_reboot"])
    cap.add_argument("--out-dir", required=True)
    cap.add_argument("--home-pages", type=int, default=3)
    cap.add_argument("--drawer-pages", type=int, default=8)
    cap.set_defaults(func=cmd_capture)

    ana = sub.add_parser("analyze", help="Match captured icons against exported .hnt PNGs.")
    ana.add_argument("--capture-dir", required=True)
    ana.add_argument("--hnt", required=True)
    ana.add_argument("--activities", help="Path to saved 'cmd package query-activities' output")
    ana.add_argument("--ncc-threshold", type=float, default=0.72)
    ana.add_argument("--mae-threshold", type=float, default=0.68)
    ana.add_argument("--score-threshold", type=float, default=0.72)
    ana.add_argument("--json", dest="json_out")
    ana.set_defaults(func=cmd_analyze)

    args = parser.parse_args()
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main())
