"""One theme per name: updating under a new file name, saving separately, renaming after a file-name-only change,
editing an opened theme, and leaving themes from elsewhere alone.
Emulator only. Needs the debug app and the QA icon pack; clears the app and its QA files."""
from pathlib import Path
import argparse
import hashlib
import io
import xml.etree.ElementTree as ET
import zipfile

from build_theme_fixture import create
from ui_driver import Driver

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "com.tzii.magicthemer"
# Not Download: its provider sometimes loses a rename, which fails saves at random.
DOCUMENTS = "/sdcard/Documents"
FOLDER = "/sdcard/HONOR/Themes"
PACK = "Magic Themer QA Pack"


def files(ui, folder):
    listing = ui.adb("shell", "ls", f"'{folder}'", check=False).splitlines()
    return sorted(name.strip() for name in listing if name.strip().startswith("QA "))


def theme(ui, folder, name):
    target = ui.output / "pulled.hnt"
    target.unlink(missing_ok=True)
    ui.adb("pull", f"{folder}/{name}", str(target))
    with zipfile.ZipFile(target) as archive:
        assert archive.testzip() is None, name
        metadata = ET.fromstring(archive.read("description.xml"))
    version = tuple(int(part) for part in metadata.findtext("version").split("."))
    return metadata.findtext("title"), version, hashlib.sha256(target.read_bytes()).hexdigest()


def settings_icon(ui, folder, name):
    theme(ui, folder, name)
    with zipfile.ZipFile(ui.output / "pulled.hnt") as archive, zipfile.ZipFile(io.BytesIO(archive.read("icons"))) as icons:
        return icons.read("com.android.settings.png")


def saved(ui, title="Theme saved"):
    ui.await_text(title, timeout=90)
    texts = " ".join(n.get("text", "") for n in ui.state())
    ui.tap(ui.await_text("Done"))
    return texts


def rename(ui, old, new):
    ui.tap(ui.find("Theme"))
    ui.edit(ui.header_control(old), new)


def save(ui):
    ui.tap(ui.await_enabled("Save theme"))


def save_as(ui, name=None, folder="Documents"):
    """The picker, optionally with another file name."""
    ui.await_text("Save", timeout=60)
    ui.device_download(folder)
    if name:
        field = next(n for n in ui.state() if n.get("class", "").endswith("EditText"))
        ui.edit(field, name)
        # A slow emulator is still typing here; saving now would cut the name short.
        ui.await_text(name)
    ui.tap(ui.await_text("Save"))


def choose_app_icon(ui):
    ui.tap(ui.find("Apps"))
    ui.edit(ui.await_text("Search apps or packages"), "Settings")
    ui.tap(ui.await_app("com.android.settings"))
    ui.tap(ui.await_text("Alternative tile", contains=True))
    # A filtered list is too short to scroll the toolbar back into view.
    ui.edit(ui.await_text("Settings"), "")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", default="emulator-5558")
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--output", default="qa/output/update")
    args = parser.parse_args()
    ui = Driver(args.serial, ROOT / args.output, args.adb)
    for folder in (DOCUMENTS, FOLDER):
        ui.adb("shell", f"rm -f {folder}/QA*.hnt*")
    ui.adb("shell", "mkdir", "-p", FOLDER, DOCUMENTS)
    ui.adb("install", "-r", str(ROOT / "app/build/outputs/apk/debug/app-debug.apk"))
    ui.adb("install", "-r", str(ROOT / "qa/iconpack/build/outputs/apk/debug/iconpack-debug.apk"))
    ui.adb("shell", "pm", "clear", PACKAGE)
    # The picker reopens in the last folder, which an earlier run may have changed.
    ui.adb("shell", "pm", "clear", "com.google.android.documentsui", check=False)
    ui.adb("logcat", "-c", "-b", "crash")
    ui.start()
    ui.choose_pack()
    ui.tap(ui.await_text(PACK, contains=True))
    ui.await_enabled("Save theme", timeout=120)

    # A new name saves without questions.
    rename(ui, PACK, "QA Update")
    save(ui)
    save_as(ui)
    saved(ui)
    assert files(ui, DOCUMENTS) == ["QA Update.hnt"], files(ui, DOCUMENTS)
    title, first, _ = theme(ui, DOCUMENTS, "QA Update.hnt")
    assert title == "QA Update"

    # The same name offers an update, which writes over the file without the picker. HONOR Themes
    # deletes a file that gets a higher version under the same name, so the file must be renamed.
    save(ui)
    ui.await_text("Update “QA Update”?", timeout=60)
    ui.await_text("QA Update.hnt", contains=True)
    ui.await_text("No changes to these icons.")
    initial = theme(ui, DOCUMENTS, "QA Update.hnt")
    ui.screenshot("update-01-prompt.png")
    ui.tap(ui.find("Cancel"))
    ui.await_text("Save cancelled", contains=True)
    assert theme(ui, DOCUMENTS, "QA Update.hnt") == initial
    save(ui)
    ui.await_text("Update “QA Update”?", timeout=60)
    ui.tap(ui.find("Update"))
    ui.await_text("Theme updated", timeout=90)
    ui.screenshot("update-02-updated.png")
    saved(ui, "Theme updated")
    assert files(ui, DOCUMENTS) == ["QA Update v2.hnt"], files(ui, DOCUMENTS)
    _, second, _ = theme(ui, DOCUMENTS, "QA Update v2.hnt")
    assert second > first, (first, second)
    print("PASS: update keeps one file and raises its version", flush=True)

    # A separate theme gets an unused name and leaves the first one alone.
    before = theme(ui, DOCUMENTS, "QA Update v2.hnt")
    save(ui)
    ui.await_text("Update “QA Update”?", timeout=60)
    ui.tap(ui.find("Save separately"))
    ui.await_text("QA Update 2")
    ui.screenshot("update-03-separate.png")
    ui.tap(ui.find("Save with new name"))
    ui.await_text("Save copy", timeout=90)
    ui.tap(ui.find("Cancel"))
    ui.await_text("Save cancelled", contains=True)
    assert theme(ui, DOCUMENTS, "QA Update v2.hnt") == before
    # Cancelling the second preview must not leave the editor on a fresh name
    # where the next save would bypass comparison and pick protection.
    save(ui)
    ui.await_text("Update “QA Update”?", timeout=90)
    ui.tap(ui.find("Save separately"))
    ui.await_text("QA Update 2")
    ui.tap(ui.find("Save with new name"))
    ui.tap(ui.await_text("Save copy", timeout=90))
    save_as(ui)
    saved(ui)
    assert files(ui, DOCUMENTS) == ["QA Update 2.hnt", "QA Update v2.hnt"], files(ui, DOCUMENTS)
    assert theme(ui, DOCUMENTS, "QA Update 2.hnt")[0] == "QA Update 2"
    assert theme(ui, DOCUMENTS, "QA Update v2.hnt") == before
    print("PASS: separate theme leaves the first untouched", flush=True)

    # Changing only the file name is pointed out and can rename the theme too.
    rename(ui, "QA Update 2", "QA Third")
    save(ui)
    save_as(ui, "QA Other.hnt")
    ui.await_text("Theme saved", timeout=90)
    ui.await_text("The file name differs from the theme name", contains=True)
    ui.screenshot("update-04-file-name.png")
    assert theme(ui, DOCUMENTS, "QA Other.hnt")[0] == "QA Third"
    ui.tap(ui.find("Use file name"))
    saved(ui, "Theme updated")
    assert files(ui, DOCUMENTS) == ["QA Other.hnt", "QA Update 2.hnt", "QA Update v2.hnt"], files(ui, DOCUMENTS)
    assert theme(ui, DOCUMENTS, "QA Other.hnt")[0] == "QA Other"
    print("PASS: the file name can become the theme name", flush=True)

    # Opening one of our themes, editing and saving it offers the same update.
    old = theme(ui, DOCUMENTS, "QA Update v2.hnt")
    ui.open_theme_file()
    ui.open_fixture("QA Update v2.hnt", "Documents")
    ui.await_enabled("Save theme copy", timeout=60)
    choose_app_icon(ui)
    ui.tap(ui.await_enabled("Save theme copy"))
    ui.await_text("Update “QA Update”?", timeout=60)
    ui.tap(ui.find("Update"))
    saved(ui, "Theme updated")
    new = theme(ui, DOCUMENTS, "QA Update v3.hnt")
    assert new[0] == "QA Update" and new[1] > old[1] and new[2] != old[2], (old, new)
    assert len(files(ui, DOCUMENTS)) == 3, files(ui, DOCUMENTS)
    print("PASS: an opened theme of ours is updated", flush=True)

    # Going back to the opened theme's own name leaves no edits, but must still rename the file just saved.
    ui.open_theme_file()
    ui.open_fixture("QA Other.hnt", "Documents")
    ui.await_enabled("Save theme copy", timeout=60)
    rename(ui, "QA Other", "QA Fourth")
    ui.tap(ui.await_enabled("Save theme copy"))
    save_as(ui, "QA Other.hnt", folder="HONOR/Themes")
    ui.await_text("The file name differs from the theme name", contains=True, timeout=90)
    assert theme(ui, FOLDER, "QA Other.hnt")[0] == "QA Fourth"
    ui.tap(ui.find("Use file name"))
    saved(ui, "Theme updated")
    assert files(ui, FOLDER) == ["QA Other.hnt"], files(ui, FOLDER)
    assert theme(ui, FOLDER, "QA Other.hnt")[0] == "QA Other"
    ui.adb("shell", f"rm -f '{FOLDER}/QA Other.hnt'")
    print("PASS: the file name can restore an opened theme's name", flush=True)

    # A theme from elsewhere is never replaced.
    fixture = create()
    ui.adb("push", str(fixture), f"{DOCUMENTS}/QA Base.hnt")
    foreign = theme(ui, DOCUMENTS, "QA Base.hnt")
    ui.open_theme_file()
    ui.open_fixture("QA Base.hnt", "Documents")
    ui.await_enabled("Save theme copy", timeout=60)
    choose_app_icon(ui)
    ui.tap(ui.await_enabled("Save theme copy"))
    ui.await_text("Theme name already used", timeout=60)
    ui.await_text("HONOR Themes may delete the earlier file itself", contains=True)
    ui.screenshot("update-05-foreign.png")
    ui.tap(ui.find("Keep same name"))
    save_as(ui)
    saved(ui)
    assert theme(ui, DOCUMENTS, "QA Base.hnt") == foreign
    copy = theme(ui, DOCUMENTS, "QA Base v6_0_1.hnt")
    assert copy[0] == "QA Base" and copy[1] > foreign[1], (foreign, copy)
    print("PASS: a theme from elsewhere is left alone", flush=True)

    # Without a save folder, the copy HONOR Themes can see is the one that stays, not the newest one.
    ui.new_theme()
    ui.await_enabled("Save theme", timeout=120)
    rename(ui, PACK, "QA Place")
    save(ui)
    save_as(ui, folder="HONOR/Themes")
    saved(ui)
    ui.open_theme_file()
    ui.open_fixture("QA Place.hnt", "HONOR/Themes")
    ui.tap(ui.await_enabled("Save theme copy", timeout=60))
    save_as(ui)
    saved(ui)
    assert "QA Place edited.hnt" in files(ui, DOCUMENTS), files(ui, DOCUMENTS)
    choose_app_icon(ui)
    ui.tap(ui.await_enabled("Save theme copy"))
    ui.await_text("Update “QA Place”?", timeout=60)
    ui.screenshot("update-07-two-folders.png")
    ui.tap(ui.find("Update"))
    saved(ui, "Theme updated")
    assert files(ui, FOLDER) == ["QA Place v2.hnt"], files(ui, FOLDER)
    assert not any(name.startswith("QA Place") for name in files(ui, DOCUMENTS)), files(ui, DOCUMENTS)
    ui.adb("shell", f"rm -f '{FOLDER}/QA Place v2.hnt'")
    print("PASS: the copy in HONOR/Themes stays there", flush=True)

    # With a save folder, every file of ours with this name becomes one.
    ui.tap(ui.header_control("More options"))
    ui.tap(ui.await_text("Settings"))
    ui.tap(ui.reveal("Choose folder"))
    ui.tap(ui.await_text("Use this folder", timeout=30))
    ui.tap(ui.await_text("Allow", timeout=15))
    ui.await_text("Themes will be saved straight to", contains=True, timeout=15)
    ui.adb("shell", f"cp '{DOCUMENTS}/QA Update v3.hnt' '{FOLDER}/QA Update (1).hnt'")
    ui.adb("shell", f"cp '{DOCUMENTS}/QA Update v3.hnt' '{FOLDER}/QA Update.hnt'")
    # The same theme in a file the app didn't make: its bytes differ, its name and designer don't.
    other = ui.output / "other.hnt"
    theme(ui, DOCUMENTS, "QA Update v3.hnt")
    other.write_bytes((ui.output / "pulled.hnt").read_bytes())
    with zipfile.ZipFile(other, "a") as archive:
        archive.comment = b"from elsewhere"
    ui.adb("push", str(other), f"{FOLDER}/QA Other phone.hnt")
    foreign = theme(ui, FOLDER, "QA Other phone.hnt")
    ui.new_theme()
    ui.await_enabled("Save theme", timeout=120)
    rename(ui, PACK, "QA Update")
    save(ui)
    ui.await_text("Update “QA Update”?", timeout=60)
    ui.await_text("can't confirm it made: HONOR/Themes/QA Other phone.hnt", contains=True)
    ui.await_text("Save separately")
    ui.screenshot("update-06-folder.png")
    picked = settings_icon(ui, DOCUMENTS, "QA Update v3.hnt")
    keep = ui.await_text("Keep my picks")
    assert keep.get("checked") == "true"
    ui.tap(keep)
    ui.await_text("Picks being replaced or removed", contains=True, timeout=90)
    assert settings_icon(ui, DOCUMENTS, "QA Update v3.hnt") == picked
    ui.tap(ui.find("Keep my picks"))
    ui.await_text("Picks kept", contains=True, timeout=90)
    ui.tap(ui.find("Update"))
    saved(ui, "Theme updated")
    assert files(ui, FOLDER) == ["QA Other phone.hnt", "QA Update v4.hnt"], files(ui, FOLDER)
    assert theme(ui, FOLDER, "QA Other phone.hnt") == foreign
    assert settings_icon(ui, FOLDER, "QA Update v4.hnt") == picked
    ui.adb("shell", f"rm -f '{FOLDER}/QA Other phone.hnt'")
    assert not any(name.startswith("QA Update v") for name in files(ui, DOCUMENTS)), files(ui, DOCUMENTS)
    assert theme(ui, FOLDER, "QA Update v4.hnt")[1] > new[1]
    print("PASS: copies collapse into one file in the save folder", flush=True)

    # An earlier file that already has the next name: the new version must not take over its path.
    ui.adb("shell", f"mv '{FOLDER}/QA Update v4.hnt' '{FOLDER}/QA Update v5.hnt'")
    save(ui)
    ui.await_text("Update “QA Update”?", timeout=60)
    ui.tap(ui.find("Update"))
    saved(ui, "Theme updated")
    assert files(ui, FOLDER) == ["QA Update v5 (1).hnt"], files(ui, FOLDER)
    print("PASS: an update never takes over the old file's path", flush=True)

    # A second identical file becomes a cleanup target. If it changes while the
    # preview is open, publishing to the first file would approve a stale update.
    original = "QA Update v5 (1).hnt"
    duplicate = "QA Update backup.hnt"
    ui.adb("shell", f"cp '{FOLDER}/{original}' '{FOLDER}/{duplicate}'")
    before = theme(ui, FOLDER, original)
    save(ui)
    ui.await_text("Update “QA Update”?", timeout=90)
    ui.await_text(duplicate, contains=True)
    ui.adb("shell", f"echo changed >> '{FOLDER}/{duplicate}'")
    ui.tap(ui.find("Update"))
    ui.await_text("changed or was removed", contains=True, timeout=90)
    assert files(ui, FOLDER) == sorted([original, duplicate])
    assert theme(ui, FOLDER, original) == before
    print("PASS: a changed sibling stops the entire update", flush=True)

    crashes = ui.adb("logcat", "-d", "-b", "crash")
    assert PACKAGE not in crashes, crashes
    print("All update checks passed.", flush=True)


if __name__ == "__main__":
    main()
