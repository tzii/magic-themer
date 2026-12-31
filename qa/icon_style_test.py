"""Icon shape, roundness, HONOR's Icon rounding levels, and light/dark system icons in saved themes.
Emulator only. Needs the debug app, the QA icon pack and Pillow; clears the app and its QA files."""
from pathlib import Path
import argparse
import io
import re

from PIL import Image

from archive_checks import check_png, read_theme
from ui_driver import Driver
from update_theme_test import DOCUMENTS, PACK, PACKAGE, ROOT, save_as, saved

CONFIG = "icon_masks/icons_config.xml"
LEVELS = ["round_2", "default", "round_3", "round_4"]


def alpha(data):
    return Image.open(io.BytesIO(data)).convert("RGBA").getchannel("A")


def opaque(data):
    return sum(alpha(data).histogram()[200:])


def tile_brightness(data):
    """How bright the tile is just inside the middle of the left edge."""
    r, g, b, a = Image.open(io.BytesIO(data)).convert("RGBA").getpixel((8, 96))
    assert a > 200
    return (r * 299 + g * 587 + b * 114) // 1000


def reveal_on_theme(ui, text):
    """Scroll the Theme form, not a chip row, until [text] is on screen."""
    for direction in (1, 1, 1, 1, 1, -1, -1, -1, -1, -1, -1, -1, -1):
        nodes = ui.state()
        node = ui.find(text, nodes)
        if node is not None:
            left, top, right, bottom = ui.bounds(node)
            if right - left > 20 and bottom - top > 40:
                return node
        form = max((n for n in nodes if n.get("scrollable") == "true" and "Horizontal" not in n.get("class", "")),
                   key=lambda n: (ui.bounds(n)[3] - ui.bounds(n)[1]))
        x1, y1, x2, y2 = ui.bounds(form)
        high, low = y1 + (y2 - y1) * 2 // 5, y1 + (y2 - y1) * 4 // 5
        start, end = (low, high) if direction > 0 else (high, low)
        # The far left edge avoids the slider and the chip rows.
        ui.adb("shell", "input", "swipe", str(x1 + 12), str(start), str(x1 + 12), str(end), "400")
    raise AssertionError(f"Could not reveal {text!r} on the Theme tab")


SHAPES = ["Pack default", "Squircle", "Rounded square", "Circle", "Teardrop"]


def pick(ui, name):
    """Choose a chip, sliding the shapes' row when it is off to the side."""
    if name in SHAPES:
        reveal_on_theme(ui, "Icon shape")
        nodes = ui.state()
        visible = [shape for shape in SHAPES if ui.find(shape, nodes) is not None]
        assert visible, "No shape chips under the heading"
        _, top, _, bottom = ui.bounds(ui.find(visible[0], nodes))
        y = str((top + bottom) // 2)
        width = int(re.findall(r"\d+", ui.adb("shell", "wm", "size"))[-2])
        left, right = str(width // 6), str(width * 4 // 5)
        start, end = (right, left) if SHAPES.index(name) >= 3 else (left, right)
        ui.adb("shell", "input", "swipe", start, y, end, y, "300")
        ui.tap(ui.await_text(name))
    else:
        ui.tap(reveal_on_theme(ui, name))
    # The first icons add a preview row, which can push the chips off the screen.
    chosen = ui.await_text(name) if name in SHAPES else reveal_on_theme(ui, name)
    assert chosen.get("checked") == "true", name


def export(ui, name, button="Save theme", *, review=False):
    ui.tap(ui.await_enabled(button))
    if review:
        ui.tap(ui.await_text("Save copy", timeout=180))
    save_as(ui)
    report = saved(ui)
    target = ui.output / f"{name}.hnt"
    target.unlink(missing_ok=True)
    ui.adb("pull", f"{DOCUMENTS}/{name}.hnt", str(target))
    outer, icons, metadata = read_theme(target)
    for path, data in icons.items():
        if path.endswith(".png"):
            check_png(data)
    return outer, icons, metadata.findtext("title"), report


def retitle(ui, title):
    field = None
    for _ in range(6):
        nodes = ui.state()
        field = next((n for n in nodes if n.get("class", "").endswith("EditText") and n.get("text", "").startswith(("QA ", PACK))), None)
        if field is not None:
            break
        reveal_on_theme(ui, "Icon shape")
        ui.adb("shell", "input", "swipe", "12", "900", "12", "1700", "400")
    assert field is not None, "No theme name field"
    ui.edit(field, title)


def package_icons(icons):
    return {name: data for name, data in icons.items() if name.endswith(".png") and "/" not in name and not name.startswith("icon_")}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", default="emulator-5556")
    parser.add_argument("--adb", default="adb")
    args = parser.parse_args()
    ui = Driver(args.serial, ROOT / "qa/output/icon-style", args.adb)
    ui.adb("shell", "pm", "clear", PACKAGE)
    ui.adb("shell", f"rm -f {DOCUMENTS}/QA* {DOCUMENTS}/My?Magic?Icons?Light*")
    ui.adb("logcat", "-c")
    ui.start()

    # Light system icons alone make a theme; no icon pack is needed.
    ui.tap(ui.await_text("Theme"))
    assert ui.find("Save theme").get("enabled") == "false"
    pick(ui, "Light")
    _, alone, title, _ = export(ui, "My Magic Icons Light")
    assert title == "My Magic Icons Light" and "com.android.settings.png" in alone, (title, len(alone))
    print("PASS system icons without a pack", flush=True)

    ui.new_theme()
    ui.choose_pack()
    ui.tap(ui.await_text(PACK, contains=True))
    ui.await_text("7 icons ready to browse.")
    ui.tap(ui.find("Theme"))
    retitle(ui, "QA Plain")
    _, plain, _, _ = export(ui, "QA Plain")
    assert "icon_mask.png" not in plain and not any(name.startswith("icon_masks/") for name in plain)

    # A baked shape: every icon and the mask for other apps get the same outline.
    pick(ui, "Circle")
    ui.screenshot("circle.png")
    retitle(ui, "QA Circle")
    _, circle, _, report = export(ui, "QA Circle")
    assert "icon shape applied" in report, report
    assert set(package_icons(circle)) == set(package_icons(plain))
    for name in [*package_icons(circle), "icon_mask.png"]:
        shape = alpha(circle[name])
        assert shape.getpixel((3, 3)) == 0 and shape.getpixel((188, 188)) == 0, name
        assert shape.getpixel((96, 1)) > 200 and shape.getpixel((1, 96)) > 200, name
    assert alpha(circle["icon_border.png"]).getextrema()[1] > 0, "HONOR ignores a blank border"
    assert not any(name.startswith("icon_masks/") for name in circle)
    print("PASS circle", flush=True)

    # Rounded square with HONOR's slider: square artwork and four growing levels.
    pick(ui, "Rounded square")
    reveal_on_theme(ui, "Roundness: 24%")
    ui.tap(reveal_on_theme(ui, "Adjustable in HONOR Themes"))
    ui.screenshot("rounded.png")
    retitle(ui, "QA Adjust")
    _, adjustable, _, report = export(ui, "QA Adjust")
    assert "adjustable in HONOR Themes" in report, report
    for name, data in package_icons(adjustable).items():
        assert alpha(data).getextrema() == (255, 255), f"{name} would be cut twice"
    kept = [opaque(adjustable[f"icon_masks/{level}.png"]) for level in LEVELS]
    assert kept == sorted(kept, reverse=True) and len(set(kept)) == 4, kept
    assert all(f">{level}<".encode() in adjustable[CONFIG] for level in LEVELS)
    assert opaque(adjustable["icon_mask.png"]) == kept[1]
    print("PASS adjustable", flush=True)

    # Light and dark system icons, each under its own name.
    pick(ui, "Pack default")
    assert ui.find("Adjustable in HONOR Themes") is None
    retitle(ui, "QA System")
    versions = {}
    for style in ("Light", "Dark"):
        pick(ui, style)
        ui.screenshot(f"system-{style.lower()}.png")
        _, icons, title, _ = export(ui, f"QA System {style}")
        assert title == f"QA System {style}", title
        versions[style] = icons
    light, dark = versions["Light"], versions["Dark"]
    settings = "com.android.settings.png"
    assert len({plain[settings], light[settings], dark[settings]}) == 3
    assert tile_brightness(light[settings]) > 200 and tile_brightness(dark[settings]) < 70
    for name in (f"{PACKAGE}.png", "dev.magicthemer.fixture.png", "com.example.future.png"):
        assert plain[name] == light[name] == dark[name], f"{name} isn't a system app"
    print("PASS system icons", flush=True)

    # An opened theme's own icons take the new shape too.
    ui.open_theme_file()
    ui.open_fixture("QA Plain.hnt", "Documents")
    ui.await_text("Save theme copy", timeout=45)
    ui.tap(ui.await_text("Theme"))
    pick(ui, "Circle")
    retitle(ui, "QA Reshaped")
    _, reshaped, _, _ = export(ui, "QA Reshaped", "Save theme copy")
    assert set(package_icons(reshaped)) == set(package_icons(plain))
    for name in package_icons(reshaped):
        shape = alpha(reshaped[name])
        assert shape.getpixel((3, 3)) == 0 and shape.getpixel((96, 1)) > 200, name
    print("PASS opened theme", flush=True)

    # An opened adjustable theme keeps its slider, so icons added to it must fill the square as well.
    ui.open_theme_file()
    ui.open_fixture("QA Adjust.hnt", "Documents")
    ui.await_text("Save theme copy", timeout=45)
    ui.tap(ui.await_text("Theme"))
    pick(ui, "Dark")
    retitle(ui, "QA Adjust Dark")
    _, extended, _, _ = export(ui, "QA Adjust Dark", "Save theme copy")
    assert extended[settings] != adjustable[settings] and tile_brightness(extended[settings]) < 70
    for name, data in package_icons(extended).items():
        assert alpha(data).getextrema() == (255, 255), f"{name} would be cut twice"
    for name in [f"icon_masks/{level}.png" for level in LEVELS] + [CONFIG]:
        assert extended[name] == adjustable[name], name
    print("PASS opened adjustable theme", flush=True)

    # An icon the user chose survives Dark, also after the saved theme is opened again.
    ui.new_theme()
    ui.choose_pack()
    ui.tap(ui.await_text(PACK, contains=True))
    ui.await_text("7 icons ready to browse.")
    ui.tap(ui.await_text("Apps"))
    for app, search in (("com.android.settings", "Search apps or packages"), ("com.android.vending", "com.android.settings")):
        ui.edit(ui.await_text(search), app)
        ui.tap(ui.await_app(app))
        ui.tap(ui.await_text("Alternative tile", contains=True))
    ui.tap(ui.await_text("Theme"))
    retitle(ui, "QA Chosen")
    _, chosen, _, _ = export(ui, "QA Chosen")
    assert chosen[settings] != plain[settings]
    ui.open_theme_file()
    ui.open_fixture("QA Chosen.hnt", "Documents")
    ui.await_text("Save theme copy", timeout=45)
    ui.tap(ui.await_text("Theme"))
    pick(ui, "Dark")
    retitle(ui, "QA Chosen Dark")
    _, kept_choice, _, _ = export(ui, "QA Chosen Dark", "Save theme copy")
    assert kept_choice[settings] == chosen[settings], "Dark replaced the user's own icon"
    assert len(kept_choice) > len(chosen), "Dark covered no other system app"
    print("PASS chosen icon kept", flush=True)

    # The pack's Play Store icon is missing on purpose, so the theme's own one stays and must still take the new shape.
    ui.open_theme_file()
    ui.open_fixture("QA Chosen.hnt", "Documents")
    ui.await_text("Save theme copy", timeout=45)
    ui.tap(ui.await_text("Theme"))
    ui.tap(reveal_on_theme(ui, "Apply whole pack to theme"))
    pick(ui, "Rounded square")
    ui.tap(reveal_on_theme(ui, "Adjustable in HONOR Themes"))
    retitle(ui, "QA Merged Adjust")
    _, merged, _, _ = export(ui, "QA Merged Adjust", "Save theme copy", review=True)
    assert "com.android.vending.png" in merged and "icon_masks/default.png" in merged
    for name, data in package_icons(merged).items():
        assert alpha(data).getextrema() == (255, 255), f"{name} kept its old shape under HONOR's masks"
    print("PASS merged pack with a missing icon", flush=True)

    ui.new_theme()
    ui.choose_pack()
    ui.tap(ui.await_text(PACK, contains=True))
    ui.await_text("7 icons ready to browse.")
    ui.tap(ui.find("Theme"))

    # Both choices survive a restart.
    pick(ui, "Teardrop")
    ui.start()
    ui.tap(ui.await_text("Theme"))
    pick(ui, "Dark")
    reveal_on_theme(ui, "Icon shape")
    ui.adb("shell", "cmd", "uimode", "night", "yes")
    ui.await_text("Icon shape")
    ui.screenshot("dark-mode.png")
    ui.adb("shell", "cmd", "uimode", "night", "no")
    preferences = ui.adb("shell", "run-as", PACKAGE, "sh", "-c", "'cat shared_prefs/*.xml'")
    assert "TEARDROP|24|0" in preferences and ">DARK<" in preferences
    assert PACKAGE not in ui.adb("logcat", "-d", "-b", "crash")
    print("PASS: shapes, HONOR's rounding levels, and light/dark system icons are saved as chosen", flush=True)


if __name__ == "__main__":
    main()
