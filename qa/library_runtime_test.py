"""After smoke_test: pack wallpapers, a remembered save folder with replace, and Saved themes → Edit again.
Emulator only. Uses the QA icon pack's bundled wallpapers (one drawable, one asset)."""
from pathlib import Path
import argparse
import io
import time
import zipfile

from ui_driver import Driver

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "com.tzii.magicthemer"
FOLDER = "/sdcard/HONOR/Themes"
NAME = "QA Library.hnt"
UPDATED = "QA Library v2.hnt"


def tap_text(ui, *labels, timeout=20):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        nodes = ui.state()
        for label in labels:
            node = ui.find(label, nodes)
            if node is not None and node.get("bounds") != "[0,0][0,0]":
                ui.tap(node)
                return label
        time.sleep(0.5)
    raise AssertionError(f"None of {labels} appeared; see last-ui.xml")


def first_text(ui, labels, timeout=20):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        nodes = ui.state()
        for label in labels:
            if ui.find(label, nodes) is not None:
                return label
        time.sleep(0.5)
    raise AssertionError(f"None of {labels} appeared; see last-ui.xml")


def open_menu(ui, entry):
    ui.tap(ui.header_control("More options"))
    ui.tap(ui.await_text(entry))


def folder_files(ui):
    return [line.strip() for line in ui.adb("shell", "ls", f"'{FOLDER}'", check=False).splitlines() if line.strip()]


def theme_entries(ui, name):
    target = ui.output / name
    ui.adb("pull", f"{FOLDER}/{name}", str(target))
    with zipfile.ZipFile(target) as archive:
        return {info.filename: archive.read(info.filename) for info in archive.infolist()}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", default="emulator-5558")
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--output", default="qa/output/v3")
    args = parser.parse_args()
    ui = Driver(args.serial, ROOT / args.output, args.adb)
    ui.adb("shell", "rm", "-rf", f"'{FOLDER}'")
    ui.adb("shell", "mkdir", "-p", f"'{FOLDER}'")
    ui.adb("logcat", "-c", "-b", "crash")
    ui.start()
    ui.new_theme()
    ui.await_enabled("Save theme", timeout=120)

    # Remember HONOR/Themes as the save folder.
    open_menu(ui, "Settings")
    ui.tap(ui.reveal("Choose folder"))
    tap_text(ui, "Use this folder", timeout=30)
    tap_text(ui, "Allow", timeout=15)
    ui.await_text("Themes will be saved straight to", contains=True, timeout=15)

    # A wallpaper bundled inside the icon pack.
    ui.tap(ui.find("Theme"))
    ui.tap(ui.reveal("Choose"))
    ui.await_text("Choose a wallpaper", timeout=60)
    ui.await_text("2 wallpapers from your icon packs", contains=True, timeout=10)
    ui.screenshot("library-01-wallpapers.png")
    ui.tap(ui.await_text("Aurora"))
    ui.await_text("Magic Themer QA Pack · Aurora", timeout=30)
    ui.tap(ui.find("Theme"))
    for _ in range(4):
        ui.adb("shell", "input", "swipe", "540", "900", "540", "1900", "200")
    ui.edit(ui.await_text("Magic Themer QA Pack"), "QA Library")

    # Saving goes straight to the folder.
    ui.tap(ui.await_enabled("Save theme"))
    ui.await_text("Theme saved", timeout=90)
    ui.tap(ui.find("Done"))
    assert folder_files(ui) == [NAME], folder_files(ui)
    entries = theme_entries(ui, NAME)
    assert entries["wallpaper/home_wallpaper_0.jpg"][:3] == b"\xff\xd8\xff"
    assert entries["wallpaper/home_wallpaper_0.jpg"] == entries["wallpaper/unlock_wallpaper_0.jpg"]
    assert b"Magic Themer preview" in entries["preview/preview_icons_0.jpg"][:4096]

    # Saving the same theme again asks, then replaces the file under a new name: HONOR Themes
    # deletes a file whose theme gets a higher version without changing its name.
    ui.tap(ui.await_enabled("Save theme"))
    ui.await_text("Update “QA Library”?", timeout=90)
    ui.screenshot("library-02-update.png")
    ui.tap(ui.find("Update"))
    ui.await_text("Theme updated", timeout=90)
    ui.tap(ui.find("Done"))
    assert folder_files(ui) == [UPDATED], folder_files(ui)

    # Saved themes lists it once; Edit again restores the recipe.
    ui.new_theme()
    ui.await_enabled("Save theme", timeout=120)
    open_menu(ui, "Saved themes")
    ui.await_text("saved theme", contains=True, timeout=20)
    rows = [n for n in ui.state() if n.get("text", "").endswith(f"· {UPDATED} · 4 icons")]
    assert len(rows) == 1, "Replacing a file must update its Saved themes entry, not add another"
    ui.screenshot("library-03-saved.png")
    ui.tap(ui.await_text("QA Library"))
    ui.tap(ui.await_text("Edit again"))
    ui.await_text("Loaded QA Library", contains=True, timeout=120)
    ui.tap(ui.find("Theme"))
    ui.await_text("QA Library", timeout=10)
    ui.reveal("Magic Themer QA Pack · Aurora")
    ui.screenshot("library-04-edit-again.png")

    # Back to asking each time.
    open_menu(ui, "Settings")
    ui.tap(ui.reveal("Ask every time"))
    ui.await_text("Asks where to save each theme.", timeout=10)
    ui.tap(ui.find("Done"))
    # The folder grant outlives the setting until the app restarts.
    ui.start()
    ui.await_enabled("Save theme", timeout=120)

    # Saving the same name through the picker, which reopens in HONOR/Themes. The folder grant is
    # gone, so the earlier file can't be updated and the new version gets its own name. Every theme left in the folder must be a complete archive, and the
    # private safety copy of an overwritten file must be gone.
    ui.tap(ui.await_enabled("Save theme"))
    ui.await_text("Save", timeout=90)
    ui.tap(ui.await_text("Save"))
    if first_text(ui, ("Theme saved", "Replace", "Overwrite", "OK"), timeout=20) != "Theme saved":
        ui.screenshot("library-05-overwrite.png")
        tap_text(ui, "Replace", "Overwrite", "OK")
    ui.await_text("Theme saved", timeout=90)
    ui.await_text("can no longer reach an earlier save: QA Library v2.hnt", contains=True)
    ui.tap(ui.find("Done"))
    files = folder_files(ui)
    assert files == [UPDATED, "QA Library v3.hnt"], files
    for name in files:
        entries = theme_entries(ui, name)
        assert "wallpaper/home_wallpaper_0.jpg" in entries, name
    cache = ui.adb("shell", "run-as", PACKAGE, "ls", "cache", check=False)
    assert "overwrite-backup" not in cache, cache
    # The picker now remembers HONOR/Themes, where the other tests' Download navigation fails.
    ui.adb("shell", "pm", "clear", "com.google.android.documentsui", check=False)
    assert PACKAGE not in ui.adb("logcat", "-d", "-b", "crash")
    print("PASS: pack wallpaper, save folder with replace, Saved themes edit again", flush=True)


if __name__ == "__main__":
    main()
