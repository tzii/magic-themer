#!/usr/bin/env python3
"""
Golden comparison script: compares Magic Themer .hnt/.hwt archives against
HONOR built-in system themes (.hwt) on every field read by MagicOS 11's
HnThemeManager, HnLauncher6, and framework-magic loaders (see docs/RESEARCH.md).

Usage:
  python qa/golden_compare.py --golden <system.hwt>... --ours <exported.hnt>... [--json out.json]
"""

from __future__ import annotations

import argparse
import io
import json
import os
import re
import sys
import xml.etree.ElementTree as ET
import zipfile
from dataclasses import asdict, dataclass, field
from pathlib import Path
from typing import Any

from PIL import Image

FILENAME_SAFE_RE = re.compile(r"^[0-9a-zA-Z_ \t\r\n]+$")
OUTER_MAX_BYTES = 300 * 1024 * 1024
OUTER_MAX_ENTRIES = 3_000
INNER_MAX_ENTRIES = 20_000
MAX_ICON_BYTES = 256 * 1024

DESCRIPTION_FIELDS = [
    "title",
    "title-cn",
    "author",
    "designer",
    "screen",
    "version",
    "font",
    "font-cn",
    "briefInfo",
    "formatType",
    "osVersion",
    "extra",
    "themeType",
]


@dataclass
class PreviewInfo:
    path: str
    size_bytes: int
    format: str | None = None
    width: int = 0
    height: int = 0
    comment: str | None = None
    error: str | None = None


@dataclass
class IconsAudit:
    present: bool = False
    zip_bytes: int = 0
    entry_count: int = 0
    dir_entries: int = 0
    flat_root_pngs: int = 0
    adaptive_icon_dirs: int = 0
    dynamic_calendar_adaptive: bool = False
    dynamic_calendar_legacy: bool = False
    dynamic_calendar_day_sprites: int = 0
    dynamic_clock_files: list[str] = field(default_factory=list)
    has_icon_mask: bool = False
    has_icon_border: bool = False
    icon_background_count: int = 0
    border_required_violation: bool = False
    png_total: int = 0
    png_192x192: int = 0
    png_other_dims: dict[str, int] = field(default_factory=dict)
    png_other_dim_examples: list[str] = field(default_factory=list)
    png_blank_count: int = 0
    png_blank_examples: list[str] = field(default_factory=list)
    png_corrupt_count: int = 0
    png_corrupt_examples: list[str] = field(default_factory=list)
    png_oversize_count: int = 0
    max_png_bytes: int = 0
    uncompressed_bytes: int = 0
    data_descriptor_entries: int = 0
    non_1980_timestamps: int = 0
    methods: dict[str, int] = field(default_factory=dict)


@dataclass
class ThemeReport:
    path: str
    filename: str
    stem: str
    extension: str
    filename_safe_for_honor: bool
    file_size_bytes: int
    within_300mib: bool
    outer_entry_count: int
    within_3000_entries: bool
    outer_methods: dict[str, int] = field(default_factory=dict)
    outer_data_descriptor_entries: int = 0
    outer_dir_entries: int = 0
    outer_non_1980_timestamps: int = 0
    outer_top_level: list[str] = field(default_factory=list)
    description_present: bool = False
    description_fields: dict[str, str | None] = field(default_factory=dict)
    description_extra_tags: list[str] = field(default_factory=list)
    version_parts: list[int] | None = None
    previews: list[PreviewInfo] = field(default_factory=list)
    has_unlock_theme_xml: bool = False
    has_wallpaper_dir: bool = False
    has_launcher_module: bool = False
    launcher_calendar_colors: dict[str, str] = field(default_factory=dict)
    icons: IconsAudit = field(default_factory=IconsAudit)
    findings: list[str] = field(default_factory=list)


def method_name(compress_type: int) -> str:
    if compress_type == zipfile.ZIP_STORED:
        return "STORE"
    if compress_type == zipfile.ZIP_DEFLATED:
        return "DEFLATE"
    return f"METHOD_{compress_type}"


def parse_version_parts(version: str | None) -> list[int] | None:
    if not version:
        return None
    parts = version.strip().split(".")
    out: list[int] = []
    for p in parts[:3]:
        if not p.isdigit():
            return None
        out.append(int(p))
    return out


def inspect_preview(path: str, data: bytes) -> PreviewInfo:
    info = PreviewInfo(path=path, size_bytes=len(data))
    try:
        with Image.open(io.BytesIO(data)) as img:
            info.format = img.format
            info.width, info.height = img.size
            comment = img.info.get("comment")
            if isinstance(comment, bytes):
                info.comment = comment.decode("ascii", errors="replace")
            elif isinstance(comment, str):
                info.comment = comment
    except Exception as exc:
        info.error = f"{type(exc).__name__}: {exc}"
    return info


def is_blank_image(img: Image.Image) -> bool:
    rgba = img.convert("RGBA")
    alpha_extrema = rgba.getchannel("A").getextrema()
    return alpha_extrema == (0, 0)


def audit_icons_zip(data: bytes) -> IconsAudit:
    audit = IconsAudit(present=True, zip_bytes=len(data))
    adaptive_fg: set[str] = set()
    adaptive_bg: set[str] = set()

    with zipfile.ZipFile(io.BytesIO(data), "r") as zf:
        infos = zf.infolist()
        audit.entry_count = len(infos)
        for zi in infos:
            m = method_name(zi.compress_type)
            audit.methods[m] = audit.methods.get(m, 0) + 1
            if zi.flag_bits & 0x8:
                audit.data_descriptor_entries += 1
            if zi.date_time[0] > 1980:
                audit.non_1980_timestamps += 1
            audit.uncompressed_bytes += zi.file_size
            name = zi.filename

            if name.endswith("/"):
                audit.dir_entries += 1
                continue

            lower = name.lower()
            if name == "icon_mask.png":
                audit.has_icon_mask = True
            elif name == "icon_border.png":
                audit.has_icon_border = True
            elif re.match(r"^icon_background(_\d+)?\.png$", name):
                audit.icon_background_count += 1
            elif name == "dynamic_icons/com.android.calendar/ic_calendar_background.png":
                audit.dynamic_calendar_adaptive = True
            elif name == "dynamic_icons/com.android.calendar/calendar_background.png":
                audit.dynamic_calendar_legacy = True
            elif re.match(r"^dynamic_icons/com\.android\.calendar/calendar([1-9]|[12]\d|3[01])\.png$", name):
                audit.dynamic_calendar_day_sprites += 1
            elif name.startswith("dynamic_icons/com.hihonor.deskclock/") or name.startswith("dynamic_icons/com.android.deskclock/"):
                audit.dynamic_clock_files.append(name)

            parts = name.split("/")
            if len(parts) == 1 and lower.endswith(".png"):
                if not name.startswith("icon_"):
                    audit.flat_root_pngs += 1
            elif len(parts) == 2 and parts[0] != "dynamic_icons":
                if parts[1] == "foreground.png":
                    adaptive_fg.add(parts[0])
                elif parts[1] == "background.png":
                    adaptive_bg.add(parts[0])

            if lower.endswith(".png"):
                audit.png_total += 1
                raw = zf.read(zi)
                if len(raw) > audit.max_png_bytes:
                    audit.max_png_bytes = len(raw)
                if len(raw) > MAX_ICON_BYTES:
                    audit.png_oversize_count += 1
                try:
                    with Image.open(io.BytesIO(raw)) as img:
                        img.load()
                        w, h = img.size
                        if (w, h) == (192, 192):
                            audit.png_192x192 += 1
                        else:
                            dim_key = f"{w}x{h}"
                            audit.png_other_dims[dim_key] = audit.png_other_dims.get(dim_key, 0) + 1
                            if len(audit.png_other_dim_examples) < 10:
                                audit.png_other_dim_examples.append(f"{name} ({dim_key})")
                        if is_blank_image(img):
                            audit.png_blank_count += 1
                            if len(audit.png_blank_examples) < 10:
                                audit.png_blank_examples.append(name)
                except Exception as exc:
                    audit.png_corrupt_count += 1
                    if len(audit.png_corrupt_examples) < 10:
                        audit.png_corrupt_examples.append(f"{name}: {type(exc).__name__}: {exc}")

    audit.adaptive_icon_dirs = len(adaptive_fg | adaptive_bg)
    audit.border_required_violation = audit.icon_background_count > 0 and not audit.has_icon_border
    return audit


def inspect_launcher_module(data: bytes) -> dict[str, str]:
    colors: dict[str, str] = {}
    try:
        with zipfile.ZipFile(io.BytesIO(data), "r") as zf:
            for candidate in ("theme.xml", "night/theme.xml"):
                if candidate in zf.namelist():
                    root = ET.fromstring(zf.read(candidate))
                    for elem in root.findall(".//color"):
                        name = elem.attrib.get("name", "")
                        if "calendar" in name.lower():
                            colors[f"{candidate}:{name}"] = (elem.text or "").strip()
    except Exception:
        pass
    return colors


def inspect_theme(path: Path) -> ThemeReport:
    size = path.stat().st_size
    ext = path.suffix.lower().lstrip(".")
    # HONOR ThemeInfo.checkThemeFileName strips from the FIRST dot onward (RESEARCH §3).
    stem = path.name.split(".", 1)[0]
    report = ThemeReport(
        path=str(path),
        filename=path.name,
        stem=stem,
        extension=ext,
        filename_safe_for_honor=bool(FILENAME_SAFE_RE.match(stem)),
        file_size_bytes=size,
        within_300mib=size <= OUTER_MAX_BYTES,
        outer_entry_count=0,
        within_3000_entries=True,
    )

    with zipfile.ZipFile(path, "r") as zf:
        infos = zf.infolist()
        report.outer_entry_count = len(infos)
        report.within_3000_entries = len(infos) <= OUTER_MAX_ENTRIES
        top_level: set[str] = set()

        for zi in infos:
            m = method_name(zi.compress_type)
            report.outer_methods[m] = report.outer_methods.get(m, 0) + 1
            if zi.flag_bits & 0x8:
                report.outer_data_descriptor_entries += 1
            if zi.filename.endswith("/"):
                report.outer_dir_entries += 1
            if zi.date_time[0] > 1980:
                report.outer_non_1980_timestamps += 1
            top = zi.filename.split("/", 1)[0]
            if "/" in zi.filename:
                top += "/"
            top_level.add(top)

            if zi.filename == "description.xml":
                report.description_present = True
                raw_xml = zf.read(zi)
                root = ET.fromstring(raw_xml)
                seen_tags = set()
                for child in root:
                    seen_tags.add(child.tag)
                    if child.tag in DESCRIPTION_FIELDS:
                        report.description_fields[child.tag] = (child.text or "").strip()
                for tag in DESCRIPTION_FIELDS:
                    report.description_fields.setdefault(tag, None)
                report.description_extra_tags = sorted(t for t in seen_tags if t not in DESCRIPTION_FIELDS)
                report.version_parts = parse_version_parts(report.description_fields.get("version"))

            elif zi.filename.startswith("preview/") and not zi.filename.endswith("/"):
                report.previews.append(inspect_preview(zi.filename, zf.read(zi)))

            elif zi.filename == "unlock/theme.xml":
                report.has_unlock_theme_xml = True

            elif zi.filename.startswith("wallpaper/"):
                report.has_wallpaper_dir = True

            elif zi.filename == "com.hihonor.android.launcher":
                report.has_launcher_module = True
                report.launcher_calendar_colors = inspect_launcher_module(zf.read(zi))

            elif zi.filename == "icons":
                report.icons = audit_icons_zip(zf.read(zi))

        report.outer_top_level = sorted(top_level)

    # Evaluate MagicOS 11 findings against docs/RESEARCH.md ground truth
    if not report.filename_safe_for_honor:
        report.findings.append(
            f"WARN: Filename stem '{report.stem}' violates HONOR ThemeInfo.checkThemeFileName regex [0-9a-zA-Z_ \\s] "
            "-> HONOR Themes replaces internal packageName with <timestamp>.hwt."
        )
    if not report.within_300mib:
        report.findings.append("FAIL: Archive exceeds 300 MiB ResInitHelper limit.")
    if not report.within_3000_entries:
        report.findings.append("FAIL: Outer ZIP exceeds 3,000 entry limit.")
    if not report.description_present:
        report.findings.append("FAIL: Missing description.xml.")
    else:
        if report.version_parts is None:
            report.findings.append(f"WARN: <version> '{report.description_fields.get('version')}' is not dot-separated integers.")
        elif len(report.version_parts) == 1:
            report.findings.append(
                f"INFO: <version> is single integer '{report.description_fields.get('version')}'; "
                "re-exporting with identical version skips .cache refresh unless version increments (e.g. 12.0.1)."
            )
    if report.outer_data_descriptor_entries > 0:
        report.findings.append(f"WARN: Outer ZIP has {report.outer_data_descriptor_entries} data-descriptor entries.")
    if not report.icons.present:
        report.findings.append("FAIL: Missing inner 'icons' archive.")
    else:
        if report.icons.entry_count > INNER_MAX_ENTRIES:
            report.findings.append(f"FAIL: Inner 'icons' has {report.icons.entry_count} entries (> {INNER_MAX_ENTRIES}).")
        if report.icons.border_required_violation:
            report.findings.append("FAIL: icon_background_*.png present without icon_border.png (HwResourcesImpl will ignore backgrounds).")
        if 0 < report.icons.dynamic_calendar_day_sprites < 31:
            report.findings.append(
                f"WARN: Partial daily calendar sprites ({report.icons.dynamic_calendar_day_sprites}/31); expected 0 or 31."
            )
        if report.icons.dynamic_calendar_legacy and not report.icons.dynamic_calendar_adaptive:
            report.findings.append(
                "WARN: Dynamic calendar only provides legacy calendar_background.png; "
                "MagicOS 11 CalenderDynamicUpdater prefers dynamic_icons/com.android.calendar/ic_calendar_background.png (adaptive path)."
            )
        if report.icons.png_blank_count > 0:
            report.findings.append(f"FAIL: {report.icons.png_blank_count} blank (all-transparent) PNG(s): {report.icons.png_blank_examples}")
        if report.icons.png_corrupt_count > 0:
            report.findings.append(f"FAIL: {report.icons.png_corrupt_count} corrupt PNG(s): {report.icons.png_corrupt_examples}")
        if report.icons.png_oversize_count > 0:
            report.findings.append(f"WARN: {report.icons.png_oversize_count} PNG(s) exceed 256 KiB.")

    return report


def fmt_mb(n: int) -> str:
    return f"{n / (1024 * 1024):.2f} MiB"


def print_comparison(golden: list[ThemeReport], ours: list[ThemeReport]) -> None:
    all_reports = [("GOLDEN", r) for r in golden] + [("OURS", r) for r in ours]
    print("=" * 96)
    print("MAGIC THEMER GOLDEN COMPARISON REPORT (MagicOS 11 Ground-Truth Spec)")
    print("=" * 96)

    for role, r in all_reports:
        print(f"\n[{role}] {r.filename} ({fmt_mb(r.file_size_bytes)})")
        print(f"  Path:                  {r.path}")
        print(f"  Filename HONOR-safe:   {'YES' if r.filename_safe_for_honor else 'NO (contains disallowed chars)'}")
        print(f"  Outer ZIP:             {r.outer_entry_count} entries (dirs={r.outer_dir_entries}, DD={r.outer_data_descriptor_entries}, non1980={r.outer_non_1980_timestamps}), methods={r.outer_methods}")
        print(f"  Outer top-level:       {', '.join(r.outer_top_level)}")
        desc_summary = {k: v for k, v in r.description_fields.items() if v is not None}
        print(f"  description.xml:       {desc_summary}")
        if r.description_extra_tags:
            print(f"  description extra:     {r.description_extra_tags}")
        prev_str = ", ".join(
            f"{p.path} ({p.width}x{p.height} {p.format} {p.size_bytes // 1024}KB"
            + (f" [{p.comment}]" if p.comment else "")
            + ")"
            for p in r.previews
        )
        print(f"  Previews ({len(r.previews)}):          {prev_str or 'none'}")
        print(f"  Unlock/Launcher:       unlock/theme.xml={r.has_unlock_theme_xml}, wallpaper={r.has_wallpaper_dir}, launcher_mod={r.has_launcher_module}")
        if r.launcher_calendar_colors:
            print(f"  Launcher cal colors:   {r.launcher_calendar_colors}")
        ic = r.icons
        print(f"  Inner 'icons' ZIP:     {fmt_mb(ic.zip_bytes)}, {ic.entry_count} entries (dirs={ic.dir_entries}, DD={ic.data_descriptor_entries}, methods={ic.methods})")
        print(f"  Icon layout:           flat_root_pngs={ic.flat_root_pngs}, adaptive_dirs={ic.adaptive_icon_dirs}")
        print(f"  Fallback style:        mask={ic.has_icon_mask}, border={ic.has_icon_border}, backgrounds={ic.icon_background_count}")
        print(f"  Dynamic icons:         cal_day_sprites={ic.dynamic_calendar_day_sprites}, cal_adaptive={ic.dynamic_calendar_adaptive}, cal_legacy={ic.dynamic_calendar_legacy}, clock_files={len(ic.dynamic_clock_files)}")
        print(f"  PNG audit:             total={ic.png_total}, 192x192={ic.png_192x192}, other_dims={ic.png_other_dims}, blank={ic.png_blank_count}, corrupt={ic.png_corrupt_count}, max_png={ic.max_png_bytes} B")
        if ic.png_other_dim_examples:
            print(f"  Non-192x192 examples:  {ic.png_other_dim_examples[:6]}")
        if r.findings:
            print("  Findings:")
            for f in r.findings:
                print(f"    - {f}")
        else:
            print("  Findings:              NONE (clean)")

    print("\n" + "=" * 96)
    print("SIDE-BY-SIDE FIELD DELTA (Golden System Themes vs Our .hnt)")
    print("=" * 96)
    rows = [
        ("Field", "Golden System Theme(s)", "Magic Themer (.hnt)"),
        ("Outer extension", ", ".join(sorted({r.extension for r in golden})), ", ".join(sorted({r.extension for r in ours}))),
        ("<version>", ", ".join(sorted({str(r.description_fields.get('version')) for r in golden})), ", ".join(sorted({str(r.description_fields.get('version')) for r in ours}))),
        ("<screen>", ", ".join(sorted({str(r.description_fields.get('screen')) for r in golden})), ", ".join(sorted({str(r.description_fields.get('screen')) for r in ours}))),
        ("<font>", ", ".join(sorted({str(r.description_fields.get('font')) for r in golden})), ", ".join(sorted({str(r.description_fields.get('font')) for r in ours}))),
        ("Outer ZIP methods", str(sorted({k for r in golden for k in r.outer_methods})), str(sorted({k for r in ours for k in r.outer_methods}))),
        ("Outer data descriptors", str(sum(r.outer_data_descriptor_entries for r in golden)), str(sum(r.outer_data_descriptor_entries for r in ours))),
        ("Preview paths", ", ".join(sorted({p.path for r in golden for p in r.previews})), ", ".join(sorted({p.path for r in ours for p in r.previews}))),
        ("Icon style", f"adaptive={sum(r.icons.adaptive_icon_dirs for r in golden)}, flat={sum(r.icons.flat_root_pngs for r in golden)}", f"adaptive={sum(r.icons.adaptive_icon_dirs for r in ours)}, flat={sum(r.icons.flat_root_pngs for r in ours)}"),
        ("Dynamic cal adaptive", str(any(r.icons.dynamic_calendar_adaptive for r in golden)), str(any(r.icons.dynamic_calendar_adaptive for r in ours))),
        ("Dynamic cal legacy", str(any(r.icons.dynamic_calendar_legacy for r in golden)), str(any(r.icons.dynamic_calendar_legacy for r in ours))),
        ("Dynamic clock", str(any(bool(r.icons.dynamic_clock_files) for r in golden)), str(any(bool(r.icons.dynamic_clock_files) for r in ours))),
        ("Fallback border/mask", f"mask={any(r.icons.has_icon_mask for r in golden)}, border={any(r.icons.has_icon_border for r in golden)}", f"mask={any(r.icons.has_icon_mask for r in ours)}, border={any(r.icons.has_icon_border for r in ours)}"),
        ("Blank / Corrupt PNGs", f"{sum(r.icons.png_blank_count for r in golden)} / {sum(r.icons.png_corrupt_count for r in golden)}", f"{sum(r.icons.png_blank_count for r in ours)} / {sum(r.icons.png_corrupt_count for r in ours)}"),
        ("Non-192x192 PNGs", str(sum(sum(r.icons.png_other_dims.values()) for r in golden)), str(sum(sum(r.icons.png_other_dims.values()) for r in ours))),
    ]
    w0 = max(len(r[0]) for r in rows)
    w1 = max(len(r[1]) for r in rows)
    for idx, (c0, c1, c2) in enumerate(rows):
        print(f"{c0:<{w0}} | {c1:<{w1}} | {c2}")
        if idx == 0:
            print("-" * w0 + "-+-" + "-" * w1 + "-+-" + "-" * max(len(c2), 30))


def main() -> int:
    parser = argparse.ArgumentParser(description="Compare Magic Themer .hnt against HONOR system .hwt themes.")
    parser.add_argument("--golden", nargs="+", required=True, help="HONOR built-in system .hwt theme file(s)")
    parser.add_argument("--ours", nargs="+", required=True, help="Magic Themer exported .hnt/.hwt file(s)")
    parser.add_argument("--json", dest="json_out", help="Optional path to write full JSON report")
    args = parser.parse_args()

    golden_reports = [inspect_theme(Path(p)) for p in args.golden]
    ours_reports = [inspect_theme(Path(p)) for p in args.ours]
    print_comparison(golden_reports, ours_reports)

    if args.json_out:
        out_path = Path(args.json_out)
        out_path.parent.mkdir(parents=True, exist_ok=True)
        payload: dict[str, Any] = {
            "golden": [asdict(r) for r in golden_reports],
            "ours": [asdict(r) for r in ours_reports],
        }
        out_path.write_text(json.dumps(payload, indent=2), encoding="utf-8")
        print(f"\nWrote JSON report to {out_path}")

    has_fail = any(f.startswith("FAIL:") for r in ours_reports for f in r.findings)
    return 1 if has_fail else 0


if __name__ == "__main__":
    sys.exit(main())
