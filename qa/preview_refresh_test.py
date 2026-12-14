"""Open a theme whose preview an older Magic Themer drew, and check that saving redraws it.

The theme is a local file the tester supplies (it is not part of the repository):
    python qa/preview_refresh_test.py --serial emulator-5558 --theme "themes to debug/enix Icons magic themer.hnt"
"""
from pathlib import Path
import argparse
import io
import json

from PIL import Image

from archive_checks import read_theme
from smoke_test import dismiss_saved, pull
from ui_driver import Driver

ROOT = Path(__file__).resolve().parents[1]
MARKER = b"Magic Themer preview 2"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", default="emulator-5558")
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--theme", required=True, help="A theme whose preview was made by Magic Themer 0.7 or earlier")
    parser.add_argument("--output", default="qa/output/v9-preview")
    args = parser.parse_args()
    out = ROOT / args.output
    out.mkdir(parents=True, exist_ok=True)
    ui = Driver(args.serial, out, args.adb)
    source = Path(args.theme)
    before, before_icons, _ = read_theme(source)
    assert MARKER not in before["preview/preview_icons_0.jpg"][:4096], "Choose a theme with an older generated preview"

    ui.adb("shell", "rm", "-f", "'/sdcard/Download/QA Refreshed.hnt'")
    ui.adb("push", str(source), "/sdcard/Download/QA Legacy Preview.hnt")
    ui.adb("install", "-r", str(ROOT / "app/build/outputs/apk/debug/app-debug.apk"))
    ui.start()
    ui.open_theme_file()
    ui.open_fixture("QA Legacy Preview.hnt")
    ui.await_enabled("Save theme copy", timeout=180)
    ui.tap(ui.find("Theme"))
    switch = ui.reveal("Refresh preview image")
    assert switch.get("checked") == "true", "Refresh preview image should default on for a Magic Themer preview"
    ui.screenshot("05-refresh-preview-switch.png")
    print("PASS: refresh switch defaults on for an older generated preview", flush=True)

    ui.edit(ui.header_control(before_title(before)), "QA Refreshed")
    ui.tap(ui.find("Save theme copy"))
    ui.save_document(timeout=180)
    dismiss_saved(ui)
    saved = pull(ui, out, "QA Refreshed.hnt")
    after, after_icons, metadata = read_theme(saved)
    assert metadata.findtext("title") == "QA Refreshed"
    assert after_icons == before_icons, "Refreshing the preview must not touch the icons"
    preview = after["preview/preview_icons_0.jpg"]
    assert MARKER in preview[:4096]
    if before.get("preview/preview_unlock_0.jpg") == before["preview/preview_icons_0.jpg"]:
        assert after["preview/preview_unlock_0.jpg"] == preview
    image = Image.open(io.BytesIO(preview)).convert("RGB")
    assert image.size == (720, 1280)
    image.resize((360, 640)).save(out / "06-refreshed-preview.png")
    for name in before:
        if name not in ("description.xml", "preview/icon_small.jpg", "preview/preview_icons_0.jpg", "preview/preview_unlock_0.jpg"):
            assert before[name] == after[name], name
    (out / "preview-refresh-report.json").write_text(json.dumps({"source": source.name, "refreshed": True}, indent=2), encoding="utf-8")
    print("PASS: saving redraws the older preview and keeps every other member", flush=True)


def before_title(members):
    from xml.etree import ElementTree as ET
    return ET.fromstring(members["description.xml"]).findtext("title")


if __name__ == "__main__":
    main()
