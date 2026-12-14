#!/usr/bin/env python3
"""
10/10 no-force-stop discovery test for MagicOS 11 HONOR Themes.

Proves whether launching com.hihonor.android.thememanager/.PageActivity with
FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TASK causes a warm HONOR Themes
process (verified same PID, zero force-stop) to discover and index a newly
placed .hnt theme in /sdcard/HONOR/Themes/.

Requires explicit user consent before running on a physical device.
Cleans up all temporary test themes on exit.
"""

from __future__ import annotations

import argparse
import io
import json
import subprocess
import sys
import tempfile
import time
import zipfile
from pathlib import Path
from typing import Any

from PIL import Image, ImageDraw

THEMES_PKG = "com.hihonor.android.thememanager"
PAGE_ACTIVITY = f"{THEMES_PKG}/.PageActivity"
THEMES_DIR = "/sdcard/HONOR/Themes"
CACHE_DIRS = [
    f"/sdcard/Android/data/{THEMES_PKG}/files/Download/HONOR/Themes/.cache",
    f"{THEMES_DIR}/.cache",
]


def adb(serial: str, *args: str, check: bool = True) -> subprocess.CompletedProcess[str]:
    cmd = ["adb", "-s", serial, *args]
    return subprocess.run(cmd, capture_output=True, text=True, check=check)


def get_themes_pid(serial: str) -> str:
    res = adb(serial, "shell", f"pidof {THEMES_PKG}", check=False)
    return res.stdout.strip()


def make_test_hnt(path: Path, title: str, version: str = "12.0.1") -> None:
    """Create a valid minimal Magic Themer .hnt with a 192x192 non-blank icon and 720x1280 preview."""
    icon_img = Image.new("RGBA", (192, 192), (46, 125, 233, 255))
    draw = ImageDraw.Draw(icon_img)
    draw.ellipse((32, 32, 160, 160), fill=(255, 255, 255, 255))
    icon_buf = io.BytesIO()
    icon_img.save(icon_buf, format="PNG")
    icon_png = icon_buf.getvalue()

    prev_img = Image.new("RGB", (720, 1280), (24, 26, 32))
    pdraw = ImageDraw.Draw(prev_img)
    pdraw.rectangle((160, 440, 560, 840), fill=(46, 125, 233))
    prev_buf = io.BytesIO()
    prev_img.save(prev_buf, format="JPEG", quality=85)
    prev_jpg = prev_buf.getvalue()

    inner_buf = io.BytesIO()
    with zipfile.ZipFile(inner_buf, "w", compression=zipfile.ZIP_DEFLATED) as inner:
        inner.writestr("com.android.settings.png", icon_png)
    inner_bytes = inner_buf.getvalue()

    desc_xml = f"""<?xml version="1.0" encoding="UTF-8"?>
<HwTheme>
    <title>{title}</title>
    <title-cn>{title}</title-cn>
    <author>Magic Themer QA</author>
    <designer>Magic Themer QA</designer>
    <version>{version}</version>
    <font>Default</font>
    <font-cn>Default</font-cn>
    <briefInfo>Temporary discovery verification theme.</briefInfo>
</HwTheme>
""".encode("utf-8")

    with zipfile.ZipFile(path, "w", compression=zipfile.ZIP_DEFLATED) as outer:
        outer.writestr("preview/", b"")
        outer.writestr("preview/preview_icons_0.jpg", prev_jpg)
        outer.writestr("preview/preview_unlock_0.jpg", prev_jpg)
        outer.writestr("preview/icon_small.jpg", prev_jpg)
        outer.writestr("unlock/", b"")
        outer.writestr("unlock/theme.xml", b"<HWTheme />")
        outer.writestr("description.xml", desc_xml)
        outer.writestr("icons", inner_bytes)


def cache_indexed(serial: str, stem: str, title: str) -> tuple[bool, str]:
    for cdir in CACHE_DIRS:
        for folder in (f"{stem}.hnt", stem):
            check_cmd = f"if [ -f '{cdir}/{folder}/description.xml' ]; then cat '{cdir}/{folder}/description.xml'; fi"
            res = adb(serial, "shell", check_cmd, check=False)
            if title in res.stdout:
                return True, f"{cdir}/{folder}/description.xml"
    return False, ""


def cleanup_trial(serial: str, stem: str) -> None:
    adb(serial, "shell", f"rm -f '{THEMES_DIR}/{stem}.hnt'", check=False)
    for cdir in CACHE_DIRS:
        adb(serial, "shell", f"rm -rf '{cdir}/{stem}.hnt' '{cdir}/{stem}'", check=False)


def main() -> int:
    parser = argparse.ArgumentParser(description="Run N consecutive no-force-stop discovery trials on HONOR Themes.")
    parser.add_argument("--serial", required=True, help="ADB device serial")
    parser.add_argument("--trials", type=int, default=10, help="Number of trials (default 10)")
    parser.add_argument("--timeout", type=float, default=15.0, help="Seconds to wait per trial for indexing")
    parser.add_argument("--json", dest="json_out", help="Optional JSON output path")
    args = parser.parse_args()

    # Warm up HONOR Themes once before trial 1 so process is already running in memory
    adb(args.serial, "shell", f"am start -n {PAGE_ACTIVITY} -f 0x10000000", check=False)
    time.sleep(3.0)
    initial_pid = get_themes_pid(args.serial)
    print(f"Initial warm HONOR Themes PID: {initial_pid or '(not running)'}")
    if not initial_pid:
        print("ERROR: HONOR Themes process did not start (is the screen unlocked?).")
        return 2

    results: list[dict[str, Any]] = []
    created_stems: list[str] = []
    run_id = time.strftime("%H%M%S")

    try:
        with tempfile.TemporaryDirectory() as tmp:
            for trial in range(1, args.trials + 1):
                stem = f"MT_Disc_{run_id}_{trial}"
                title = f"MT Disc {run_id} {trial}"
                local_hnt = Path(tmp) / f"{stem}.hnt"
                make_test_hnt(local_hnt, title)
                created_stems.append(stem)

                # Verify brand-new theme is NOT already in cache before pushing
                pre_found, _ = cache_indexed(args.serial, stem, title)
                assert not pre_found, f"Unexpected pre-existing cache entry for {stem}"

                # Send app to background (Home) so Themes is warm in background, just like when user is in Magic Themer
                adb(args.serial, "shell", "input keyevent KEYCODE_HOME", check=False)
                time.sleep(1.0)
                pid_before = get_themes_pid(args.serial)

                # Push new .hnt into /sdcard/HONOR/Themes/
                adb(args.serial, "push", str(local_hnt), f"{THEMES_DIR}/{stem}.hnt")

                # Launch PageActivity with FLAG_ACTIVITY_NEW_TASK (0x10000000) | FLAG_ACTIVITY_CLEAR_TASK (0x00008000) (NO force-stop!)
                t0 = time.monotonic()
                adb(
                    args.serial,
                    "shell",
                    f"am start -n {PAGE_ACTIVITY} -f 0x10008000",
                )

                found = False
                cache_path = ""
                elapsed = 0.0
                while time.monotonic() - t0 < args.timeout:
                    found, cache_path = cache_indexed(args.serial, stem, title)
                    if found:
                        elapsed = time.monotonic() - t0
                        break
                    time.sleep(0.5)
                if not found:
                    elapsed = time.monotonic() - t0

                pid_after = get_themes_pid(args.serial)
                same_pid = bool(pid_before) and (pid_before == pid_after)
                ok = found and same_pid
                rec = {
                    "trial": trial,
                    "stem": stem,
                    "pid_before": pid_before,
                    "pid_after": pid_after,
                    "same_pid_no_force_stop": same_pid,
                    "indexed": found,
                    "elapsed_sec": round(elapsed, 2),
                    "cache_path": cache_path,
                    "pass": ok,
                }
                results.append(rec)
                status = "PASS" if ok else "FAIL"
                print(
                    f"Trial {trial:2d}/{args.trials}: {status} | pid={pid_before}->{pid_after} "
                    f"(same={same_pid}) | indexed={found} in {elapsed:.2f}s | {cache_path}",
                    flush=True,
                )
    finally:
        print("\nCleaning up temporary test themes and triggering cleanup scan...", flush=True)
        for stem in created_stems:
            cleanup_trial(args.serial, stem)
        # Trigger one scan so HONOR Themes removes deleted test themes from its local database
        adb(args.serial, "shell", f"am start -n {PAGE_ACTIVITY} -f 0x10008000", check=False)
        time.sleep(3.0)
        adb(args.serial, "shell", "input keyevent KEYCODE_HOME", check=False)

    passed = sum(1 for r in results if r["pass"])
    print(f"\nSUMMARY: {passed}/{args.trials} passed without force-stop.")
    if args.json_out:
        out = Path(args.json_out)
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_text(json.dumps({"passed": passed, "total": args.trials, "results": results}, indent=2), encoding="utf-8")
        print(f"Wrote JSON results to {out}")

    return 0 if passed == args.trials else 1


if __name__ == "__main__":
    sys.exit(main())
