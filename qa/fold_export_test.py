"""Continue a completed smoke session: folding keeps dialogs and exports, unsaved edits are confirmed,
and an interrupted export is reported after a restart. Emulator only; resizes stand in for a fold."""
from pathlib import Path
import argparse
import time

from ui_driver import Driver

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "com.tzii.magicthemer"
FOLDED = "1080x2400"
UNFOLDED = "2160x1920"


def resize(ui, size):
    ui.adb("shell", "wm", "size", size)
    time.sleep(1.5)


def ask_new_theme(ui):
    ui.tap(ui.header_control("More options"))
    ui.tap(ui.await_text("New theme"))
    time.sleep(0.8)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", default="emulator-5558")
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--output", default="qa/output/v3")
    args = parser.parse_args()
    ui = Driver(args.serial, ROOT / args.output, args.adb)
    ui.adb("shell", "rm", "-f", "'/sdcard/Download/QA Fold.hnt'")
    ui.adb("logcat", "-c", "-b", "crash")
    try:
        ui.start()
        ui.await_enabled("Save theme copy", timeout=60)
        ui.tap(ui.find("Theme"))
        ui.edit(ui.await_text("QA Merged"), "QA Fold")

        # An unsaved rename is confirmed, and the dialog outlives an unfold:
        # Android would dismiss it if the activity were recreated.
        ask_new_theme(ui)
        ui.await_text("Discard unsaved changes?", timeout=10)
        resize(ui, UNFOLDED)
        ui.await_text("Discard unsaved changes?", timeout=5)
        ui.screenshot("fold-01-discard-dialog-unfolded.png")
        ui.tap(ui.find("Cancel"))
        ui.await_text("QA Fold", timeout=10)

        # Fold back while the export runs; it must still reach the save picker.
        ui.tap(ui.find("Save theme copy"))
        resize(ui, FOLDED)
        ui.tap(ui.await_text("Save copy", timeout=180))
        ui.save_document()
        ui.await_text("Theme saved", timeout=45)
        ui.tap(ui.find("Done"))
        saved = ui.adb("shell", "ls", "-l", "'/sdcard/Download/QA Fold.hnt'", check=False)
        assert "QA Fold.hnt" in saved, saved

        # Once saved, starting over needs no confirmation.
        ask_new_theme(ui)
        assert ui.find("Discard unsaved changes?") is None, "Saved work should not ask to discard"
        ui.await_enabled("Save theme", timeout=60)

        # A task cut short by the process dying is reported on the next start.
        ui.adb("shell", "am", "force-stop", PACKAGE)
        ui.adb("shell", f"run-as {PACKAGE} sed -i 's#</map>#<string name=\"runningTask\">export</string></map>#' shared_prefs/builder.xml")
        ui.start()
        ui.await_text("The last export was interrupted", contains=True, timeout=30)
        ui.screenshot("fold-02-interrupted.png")
        time.sleep(1)
        prefs = ui.adb("shell", "run-as", PACKAGE, "cat", "shared_prefs/builder.xml")
        assert "runningTask" not in prefs, "The interrupted marker should clear once reported"
    finally:
        ui.adb("shell", "wm", "size", "reset", check=False)
    assert PACKAGE not in ui.adb("logcat", "-d", "-b", "crash")
    print("PASS: folding keeps dialogs and exports; unsaved edits confirmed; interruption reported", flush=True)


if __name__ == "__main__":
    main()
