"""Small emulator-only driver using UI nodes observed through uiautomator."""
from pathlib import Path
from xml.etree import ElementTree as ET
import re
import subprocess
import time


class Driver:
    def __init__(self, serial, output, adb="adb", package="com.tzii.magicthemer"):
        if not serial.startswith("emulator-"):
            raise ValueError("This QA driver only operates on an Android emulator.")
        self.serial = serial
        self.output = Path(output)
        self.output.mkdir(parents=True, exist_ok=True)
        self.binary = adb
        self.package = package

    def adb(self, *parts, check=True):
        result = subprocess.run([self.binary, "-s", self.serial, *parts], capture_output=True, check=check)
        return result.stdout.decode("utf-8", errors="replace")

    def state(self, attempts=10):
        # uiautomator gives up while the UI is still settling, e.g. just after launch; retry briefly.
        for _ in range(attempts):
            self.adb("shell", "rm", "-f", "/sdcard/magic-themer-ui.xml", check=False)
            self.adb("shell", "uiautomator", "dump", "/sdcard/magic-themer-ui.xml", check=False)
            xml = self.adb("shell", "cat", "/sdcard/magic-themer-ui.xml", check=False)
            if xml.lstrip().startswith("<?xml"):
                (self.output / "last-ui.xml").write_text(xml, encoding="utf-8")
                return list(ET.fromstring(xml).iter("node"))
            time.sleep(0.5)
        raise AssertionError("uiautomator could not dump the UI")

    def find(self, text, nodes=None, contains=False):
        for node in nodes if nodes is not None else self.state():
            for key in ("text", "content-desc"):
                value = node.get(key, "").lower()
                if (text.lower() in value) if contains else (text.lower() == value):
                    return node
        return None

    def await_text(self, text, contains=False, timeout=30):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            node = self.find(text, contains=contains)
            if node is not None:
                return node
            time.sleep(0.4)
        raise AssertionError(f"UI did not show {text!r}; see {self.output / 'last-ui.xml'}")

    def await_app(self, package, timeout=30):
        pattern = re.compile(r", " + re.escape(package) + r"(?:,|$)")
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            node = next((n for n in self.state() if pattern.search(n.get("content-desc", ""))), None)
            if node is not None:
                return node
            time.sleep(0.4)
        raise AssertionError(f"UI did not show app {package!r}; see last-ui.xml")

    def await_enabled(self, text, timeout=30):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            node = self.find(text)
            if node is not None and node.get("enabled") == "true":
                return node
            time.sleep(0.4)
        raise AssertionError(f"UI control {text!r} did not become enabled; see last-ui.xml")

    def tap(self, node):
        assert node is not None, "Expected UI node missing; see last-ui.xml"
        x1, y1, x2, y2 = self.bounds(node)
        assert x2 > x1 and y2 > y1, "Expected UI node has no visible bounds"
        self.adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
        time.sleep(0.4)

    def open_theme_file(self):
        """The Open .hnt button only shows before a source is chosen; the menu entry always works."""
        self.tap(self.header_control("More options"))
        self.tap(self.await_text("Open theme file"))
        self.discard_if_asked()

    def new_theme(self):
        self.tap(self.header_control("More options"))
        self.tap(self.await_text("New theme"))
        self.discard_if_asked()

    def discard_if_asked(self):
        """New theme and Open theme file confirm first when edits haven't been saved."""
        time.sleep(0.5)
        nodes = self.state()
        if self.find("Discard unsaved changes?", nodes) is not None:
            self.tap(self.find("Discard", nodes))

    def header_control(self, *labels):
        """Reveal the collapsing toolbar/source card by scrolling back toward the top."""
        for _ in range(5):
            nodes = self.state()
            for label in labels:
                node = self.find(label, nodes)
                if node is not None and node.get("bounds") != "[0,0][0,0]":
                    return node
            # CoordinatorLayout also advertises scrolling; drag the actual inner list/form.
            scroll = next((n for n in reversed(nodes) if n.get("scrollable") == "true"
                           and "Horizontal" not in n.get("class", "")), None)
            assert scroll is not None, f"No scroll container to reveal {labels}"
            left, top, right, bottom = self.bounds(scroll)
            x = (left + right) // 2
            self.adb("shell", "input", "swipe", str(x), str(top + (bottom - top) // 4),
                     str(x), str(top + (bottom - top) * 3 // 4), "300")
            time.sleep(0.3)
        raise AssertionError(f"Could not reveal header control {labels}")

    @staticmethod
    def bounds(node):
        coords = list(map(int, re.findall(r"\d+", node.get("bounds", ""))))
        assert len(coords) == 4
        return coords

    def reveal(self, text, contains=False):
        for _ in range(8):
            nodes = self.state()
            node = self.find(text, nodes, contains)
            if node is not None and node.get("bounds") != "[0,0][0,0]":
                return node
            scroll = next((n for n in nodes if n.get("scrollable") == "true"), None)
            assert scroll is not None, f"No scroll container for {text}"
            x1, y1, x2, y2 = self.bounds(scroll)
            x = (x1 + x2) // 2
            self.adb("shell", "input", "swipe", str(x), str(y1 + (y2 - y1) * 3 // 4),
                     str(x), str(y1 + (y2 - y1) // 4), "300")
            time.sleep(0.3)
        raise AssertionError(f"Could not reveal {text}")

    def edit(self, node, value):
        assert node is not None
        if not node.get("class", "").endswith("EditText"):
            text = node.get("text", "")
            node = next((n for n in self.state() if n.get("class", "").endswith("EditText") and n.get("text") == text), None)
        assert node is not None, "Text input missing; refuse to type into a label"
        self.tap(node)
        self.adb("shell", "input", "keycombination", "KEYCODE_CTRL_LEFT", "KEYCODE_A")
        self.adb("shell", "input", "keyevent", "KEYCODE_DEL")
        if value:
            self.adb("shell", "input", "text", value.replace(" ", "%s"))
        self.adb("shell", "input", "keyevent", "KEYCODE_BACK")

    def screenshot(self, name):
        self.adb("shell", "screencap", "-p", "/sdcard/magic-themer-shot.png")
        self.adb("pull", "/sdcard/magic-themer-shot.png", str(self.output / name))

    def start(self):
        self.adb("shell", "am", "force-stop", self.package)
        self.adb("shell", "am", "start", "-f", "0x10008000", "-n", f"{self.package}/dev.magicthemer.MainActivity")
        # Choose pack shows until a source is chosen; afterwards the pack card offers Change.
        deadline = time.monotonic() + 180
        while time.monotonic() < deadline:
            nodes = self.state()
            node = self.find("Choose pack", nodes)
            if node is None:
                node = self.find("Change", nodes)
            if node is not None and node.get("enabled") == "true":
                return
            time.sleep(0.4)
        raise AssertionError("Magic Themer did not finish loading; see last-ui.xml")

    def choose_pack(self):
        self.tap(self.header_control("Choose pack", "Change"))

    def downloads(self):
        nodes = self.state()
        root = self.find("Show roots", nodes)
        if root is None:
            root = self.find("Navigate up", nodes)
        if root is not None:
            self.tap(root)
            self.await_text("Downloads")
            target = next((n for n in self.state() if n.get("text") == "Downloads" and n.get("resource-id") == "android:id/title"), None)
            self.tap(target)

    def open_fixture(self, filename, folder="Download"):
        self.await_text("Show roots")
        node = self.find(filename)
        if node is not None:
            self.tap(node)
            return
        self.tap(self.find("Show roots"))
        self.await_text("sdk_gphone64_x86_64")
        root = next((n for n in self.state() if n.get("text") == "sdk_gphone64_x86_64" and n.get("resource-id") == "android:id/title"), None)
        self.tap(root)
        self.await_text("Files on sdk_gphone64_x86_64")
        for part in folder.split("/"):
            self.tap(self.folder_row(part))
            time.sleep(0.5)
        self.tap(self.reveal(filename))

    def folder_row(self, name, timeout=15):
        """The picker's row for a folder; its filter chips can carry the same label."""
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            row = next((n for n in self.state() if n.get("text") == name and n.get("resource-id") == "android:id/title"), None)
            if row is not None:
                return row
            time.sleep(0.4)
        raise AssertionError(f"The picker did not list folder {name!r}")

    def device_download(self, folder="Download"):
        """Device storage → [folder]. The Downloads root intermittently loses the
        .partial rename back ("Identical paths …; not moving") and fails verification."""
        # Compare with None: an XML element without children is false, so `or` would skip it.
        deadline = time.monotonic() + 15
        root = None
        while root is None:
            assert time.monotonic() < deadline, "The picker did not offer its storage list"
            nodes = self.state()
            root = next((n for n in (self.find("Show roots", nodes), self.find("Navigate up", nodes)) if n is not None), None)
        self.tap(root)
        self.await_text("sdk_gphone64_x86_64")
        device = next((n for n in self.state() if n.get("text") == "sdk_gphone64_x86_64" and n.get("resource-id") == "android:id/title"), None)
        self.tap(device)
        self.await_text("Files on sdk_gphone64_x86_64")
        for part in folder.split("/"):
            self.tap(self.folder_row(part))
            time.sleep(0.5)
        time.sleep(0.5)

    def save_document(self, timeout=60):
        self.await_text("Save", timeout=timeout)
        self.device_download()
        self.tap(self.await_text("Save"))
