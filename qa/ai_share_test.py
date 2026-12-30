"""Share an AI grid prompt to another app and get the finished grid split automatically."""
from pathlib import Path
import argparse
import time

from ui_driver import Driver

ROOT = Path(__file__).resolve().parents[1]


def build_prompt(ui):
    """Open a 2x2 prompt for four missing apps."""
    ui.tap(ui.header_control("More options"))
    ui.tap(ui.await_text("Ask AI (batch grid)"))
    ui.await_text("Ask AI in bulk")
    ui.tap(ui.find("2×2 (up to 4)"))
    ui.tap(ui.find("Select first"))
    ui.await_text("4 of 4 selected")
    ui.tap(ui.find("Build prompt"))
    ui.await_enabled("Share to AI", timeout=60)


def share_to_ai(ui):
    """Build a prompt, open the share sheet and return the stand-in AI app and every label seen on the way."""
    build_prompt(ui)
    ui.tap(ui.await_enabled("Share to AI", timeout=60))
    ui.await_text("Sharing image")
    seen = set()
    for _ in range(8):
        nodes = ui.state()
        seen.update(node.get("text", "") for node in nodes)
        target = ui.find("QA AI", nodes)
        if target is not None:
            return target, seen
        ui.adb("shell", "input", "swipe", "540", "2000", "540", "1100", "300")
        time.sleep(0.5)
    raise AssertionError("The share sheet did not list the stand-in AI app")


def send_grid(ui, *flags):
    ui.adb("shell", "am", "start", *flags, "-n", "dev.magicthemer.fixture/.FakeAiActivity")
    ui.tap(ui.await_text("Send grid back"))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", default="emulator-5558")
    parser.add_argument("--adb", default="adb")
    args = parser.parse_args()
    ui = Driver(args.serial, ROOT / "qa/output/ai-share", args.adb)
    ui.adb("logcat", "-c", "-b", "crash")
    ui.adb("shell", "pm", "clear", "com.tzii.magicthemer")
    ui.start()
    ui.choose_pack()
    ui.tap(ui.await_text("Magic Themer QA Pack", contains=True))
    ui.await_enabled("Save theme", timeout=60)
    failures = []

    target, seen = share_to_ai(ui)
    ui.screenshot("share-sheet.png")
    if "Use as app icon" in seen:
        failures.append("Magic Themer offers itself in its own share sheet")
    ui.tap(target)
    back = ui.await_text("Send grid back")
    # Leave time for Magic Themer to stop and save its state behind the AI app.
    time.sleep(3)
    ui.tap(back)
    deadline = time.monotonic() + 30
    review = single = None
    while review is None and single is None and time.monotonic() < deadline:
        nodes = ui.state()
        review, single = ui.find("Review AI grid", nodes), ui.find("Choose an app", nodes)
        time.sleep(0.4)
    ui.screenshot("returned-grid.png")
    if review is None:
        failures.append("the returned grid was not split" + (" but treated as one icon" if single is not None else ""))
    assert not failures, "; ".join(failures)
    print("PASS: the grid an AI app sends back is split, and Magic Themer isn't its own share target")

    # A share sheet closed without choosing an app must not split the next shared image.
    ui.start()
    share_to_ai(ui)
    for _ in range(3):  # Back first collapses an expanded sheet.
        if not any(node.get("package") == "com.android.intentresolver" for node in ui.state()):
            break
        ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")
        time.sleep(1)
    send_grid(ui)
    ui.await_text("Choose an app")
    assert ui.find("Review AI grid") is None
    print("PASS: a cancelled share leaves the next image as a single icon")

    # AI apps can reuse one address for every image, so the same one must arrive again after a restart.
    ui.adb("shell", "am", "force-stop", "com.tzii.magicthemer")
    send_grid(ui)
    ui.await_text("Choose an app", timeout=60)
    print("PASS: an image from an address used before is accepted after a restart")

    # Backing out of the picker behind Import AI grid must not split the next shared image either.
    ui.start()
    build_prompt(ui)
    ui.tap(ui.reveal("Import AI grid"))
    deadline = time.monotonic() + 30
    # Which image picker opens depends on the Android version.
    while any(node.get("package") == ui.package for node in ui.state()):
        assert time.monotonic() < deadline, "No image picker opened"
        time.sleep(0.4)
    ui.screenshot("grid-picker.png")
    ui.adb("shell", "input", "keyevent", "KEYCODE_BACK")
    ui.await_text("Needs icon", contains=True)
    send_grid(ui)
    ui.await_text("Choose an app")
    assert ui.find("Review AI grid") is None
    print("PASS: a cancelled grid import leaves the next image as a single icon")
    assert "com.tzii.magicthemer" not in ui.adb("logcat", "-d", "-b", "crash")


if __name__ == "__main__":
    main()
