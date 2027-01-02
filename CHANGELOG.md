# Changelog

## 0.10.0

- **Icon shape**: give every icon in a theme the same outline (squircle, rounded square, circle or teardrop) with a live preview. Rounded squares have an adjustable roundness. Tiles are extended to fill the new shape and free-standing glyphs get a plain tile, so no second edge shows. The shape also applies to apps the theme doesn't cover, and to opened themes.
- **Adjustable in HONOR Themes**: optionally export rounded squares so HONOR Themes' own **Icon rounding** slider can change the corners later. Tested on a Magic V5 with MagicOS 11.
- **Light and dark HONOR system apps**: redraw the phone's own system icons as a matching light or dark set. MagicOS can't switch a theme's icons with dark mode, so each version is saved as its own theme.
- **Review icon changes before updating**: preview added, changed and removed icons side by side when updating a saved theme or applying a pack to an opened theme. **Keep my picks** starts on by default (while still honoring explicit icon resets across process restarts), and **Save separately** keeps the earlier copy untouched.
- **Recover interrupted overwrites**: keeps a verified private recovery copy if an update fails mid-write, enforces safe archive limits, and binds reviewed updates to the exact target archive and title.
- **AI grids split by themselves**: after **Share to AI**, sharing the finished grid back to Magic Themer opens the split view instead of asking for one app.
- **Share to AI** no longer lists Magic Themer itself.

## 0.9.1

- **Lighter saving of large themes**: exports now stream with reused buffers. In a 20,000-icon benchmark, total allocations fell from 1,594 MiB to 25 MiB, and the exported `.hnt` file is byte-for-byte the same as before.
- **Faster browsing of opened themes**: Magic Themer keeps the theme's icon archive open instead of reopening it for every thumbnail. Reading 200 icons from a 20,000-icon theme took 30 ms instead of 348 ms in the same benchmark.
- **Lighter icon previews**: original app icons are decoded at preview size instead of full resolution, and pack icon lookups and blank-icon checks do less work.
- **Cleaner app screens**: the Apps list shows status badges only for exceptions and your own changes, **Style unmatched apps** and **Live calendar icon** appear only when the pack supports them, and descriptions are shorter in English and Italian.
- Refreshed launcher icon: the same mascot with flat, bolder shading, a larger four-colour app tile and a deeper background, so it stays readable at small sizes. The themed (monochrome) icon, store icon, README icon and website mascot match.
- **Redesigned website**: the project page now opens with a real before/after icon comparison from a Magic V5.
- **Build tooling**: Gradle 9.9.3, with build and configuration caching for faster development and CI builds. Release builds bypass both caches (see `docs/RELEASING.md`).

## 0.9.0

- **Custom image icons for any app**: pick any image directly from an app's icon picker (**Pick image**), adjust it in a live editor (shape, fit/fill, scale, solid background removal, and empty padding trim), and share images back into Magic Themer via the translucent `ShareIconActivity`.
- **Quick share to AI assistants (Ask AI)**: generates an offline style reference sheet from the active pack alongside a ready-made prompt tailored to the pack's visual style for Gemini, ChatGPT, and other AI tools (with clipboard fallback).
- **Bulk workflows**: 2×2 / 3×3 AI batch grid prompts with auto-slicing, multi-image picker and multi-share queue with offline filename auto-matching (`BatchIconMatcher`), and per-pack saved style presets with rapid **Use & next**.
- **Auto-match pack icon sizing & shape**: analyzes the active pack's optical fill and framing to size, trim, and match custom icons automatically, with **Match pack** / **Reset style** controls and 1% scale steps.
- **On-device QA polish (HONOR MagicOS 11)**: pinned non-clipping dialog button footers on narrow cover displays, `ACTION_OPEN_DOCUMENT` multi-image picking to preserve real filenames on Android 13+, and durable chooser-callback handling so cancelling a batch AI share never leaves grid slicing armed.
- Full English and Italian translations.

## 0.8.1

- **Fixed: an updated theme could disappear from HONOR Themes.** When a theme gets a higher version without a new file name, HONOR Themes deletes the file during its next scan. In 0.8.0 this could happen after **Replace** in a save folder, or after overwriting a file in the picker. Updates now always get a new file name (`Name v2.hnt`, `Name v3.hnt`, …), and the old file is removed only once the new one is verified. Confirmed on a Magic V5 with MagicOS 11.
- **One theme per name**: HONOR Themes tells themes apart by name and designer, not by file name. Saving a theme whose name you already used now offers **Update**, which leaves one up-to-date file, or **Save separately**, which suggests an unused name. This also applies to your own themes opened from a file.
- Updating replaces only files Magic Themer made, recognised by their exact contents. It never deletes themes from elsewhere; the app tells you where the name is already used instead, and warns that HONOR Themes itself may delete the earlier file if you keep the same name.
- When you change only the file name in the picker, the app points out that HONOR Themes will still show the old theme name, and **Use file name** renames the theme to match.

## 0.8.0

- **Save folder**: choose a folder once in **Settings → Saving** (it opens at Internal storage › HONOR › Themes) and **Save theme** writes there without the picker. If a file with the same name exists, it asks whether to replace it (only after the new file is verified), keep both, or save elsewhere.
- **Wallpaper** (experimental, needs phone check): **Theme → Wallpaper** adds a home and lock screen wallpaper to the theme. It lists wallpapers bundled inside your installed icon packs (resources and `assets/wallpapers`) or uses a photo you pick. Nothing is downloaded; the app still has no internet permission. The preview image uses it as its backdrop.
- **Saved themes** (menu): every theme you save is listed with its preview, date and icon count. **Edit again** restores a new theme's pack, icon choices, details and wallpaper, so you can export it again after the pack updates; the list marks themes whose pack has been updated. **Open file** edits a copy of the saved file.
- **Theme previews that fit HONOR's grids**: Themes' Downloads and Icons grids show only a centre crop of a theme's preview, so older previews showed four small icons on a pale strip, and white icons all but vanished. Previews now place two rows of three large icons inside that crop like the built-in themes, with more rows and the title above and below it for the full-screen view. The background is dark unless the icons' outlines would hide on it (black line icons, dark tiles); then it is light. The phone, messages, camera, gallery, settings and other familiar apps come first, and icons are drawn from sharper 160 px renders.
- **Refresh preview image** (imported themes, in **Theme → File**): redraws an imported theme's preview from its icons. It is on when the preview was made by Magic Themer, including the older pale ones, so saving a theme made with an earlier version updates its preview; off keeps an author's artwork. A matching lock screen preview is updated with it.
- Renamed copies of an imported theme are offered as `Name.hnt` (while same-title copies use `Name edited.hnt` with HONOR-safe `[0-9A-Za-z_ ]` filenames so HONOR Themes never falls back to `<timestamp>.hwt`); the out-of-memory message is translated.
- **No force-stop on MagicOS 11**: **Open Themes** launches `com.hihonor.android.thememanager/.PageActivity` with `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TASK`, triggering HONOR Themes' local scan automatically on a warm process (verified 10/10 on Magic V5 / MagicOS 11).
- **Retained screen state (`MainViewModel`)**: folding, unfolding, rotating, dark-mode switches, font-scale changes, or locale changes keep active exports, imports, saves, and pending folder-replace prompts alive without restarting work. **New theme** and **Open theme file** ask before discarding icon choices or details that haven't been saved.
- Every warning and error message is now translated, including icon pack and theme diagnostics. A system error keeps its technical detail after a translated summary.
- **Streamed exports up to 220 MiB within HONOR's 20,000-icon limit**: streams new whole-pack exports straight to disk (raising the icon budget from 64 MiB to 220 MiB) and enforces HONOR's 20,000-entry inner `icons` ZIP cap while automatically prioritizing installed apps and custom picks first on huge packs like Arcticons.
- **Edited theme naming, version bumps & previous customizations**: prompts with an incremented theme name (`Name 2`, `Name 3`, …) when saving edits to an imported theme whose internal title is unchanged, automatically bumps 3-part `<version>` (`12.0.1` → `12.0.2`) on same-title re-exports so `.cache` refreshes, and highlights previously customized apps under **Customized** when reopening a theme.
- **Style unmatched apps like the pack** (opt-in in **Theme**): parses `<iconback>`, `<iconmask>`, `<iconupon>`, and `<scale>` from `appfilter.xml`, rejects blank placeholder drawables, and exports non-blank `icon_mask.png`, `icon_background_*.png`, and `icon_border.png` so HONOR can style uncovered apps.
- **Live calendar icon** (opt-in in **Theme**): exports the pack's real per-day calendar icons (`dynamic_icons/com.android.calendar/calendar1.png` … `calendar31.png`) so HONOR Calendar displays the pack's exact artwork for each day of the month (working on frameless line-art packs like Arcticons too, with ghost-free background reconstruction as fallback for incomplete packs). Also automatically strips legacy blank `icon_mask.png` entries when editing older themes.
- **Framework unthemeable detection**: flags both `resources.arsc` package mismatches and HONOR's hardcoded `"shortcut"` / `".cts"` framework exclusions (honoring the framework allowlist) under **HONOR can't theme**.
- **In-app "Report result" (zero telemetry)**: formats a transparent plain-text device compatibility report that you review and choose to copy, share, or open as a prefilled GitHub issue; the app remains completely offline with zero `INTERNET` permission.
- **Reproducible signed builds**: disables `vcsInfo` alongside `dependenciesInfo` for byte-for-byte reproducible release APKs (ready for F-Droid + Obtainium; see `docs/FDROID.md`).
- **Translations & Italian UI**: moved app UI text into Android string resources (`values/strings.xml`) and added an Italian translation (`values-it/strings.xml`). Pack and theme diagnostics are translated too.
- **Share icon requests**: share the **Needs icon** list as a formatted icon request (app names, `ComponentInfo`, Play Store links, and `appfilter.xml` entries) from the **Needs icon** filter or menu.
- **Store metadata & issue templates**: added Fastlane metadata (`fastlane/metadata/android/`) in English and Italian for F-Droid / Obtainium, plus GitHub issue forms for bug and device compatibility reports.
- **Toolchain & Android 17**: updated to Gradle 9.9.2, Android Gradle Plugin 9.5.3, Kotlin 2.4.21, Material Components 1.14.0, and `compileSdk` / `targetSdk` 37.
- Redrawn, cuter launcher icon: a bigger round head with glossy eyes, blush and a happy smile, and tiny paws hugging the palette card. The tall ribbon on the right is gone. The themed (monochrome) icon, the README icon and the website mascot match.

## 0.7.1

- Android application ID is now `com.tzii.magicthemer`, matching the developer naming used by ThystTV. The visible name remains Magic Themer, and the permanent release signing key is unchanged.
- Android installs this as a separate app from v0.7.0 and earlier (`dev.magicthemer`). Export any themes you want to keep from the old app, then open them in the new app. Saved settings and assignments do not transfer automatically.

## 0.7.0

First public release, under the GNU GPL v3.

- **Original icons** in **Apps** (and in **Settings**) shows each app's own icon instead of the icon from the theme applied on the phone, so you can see which apps a custom theme already covers. HONOR swaps in the theme icon when an app's icon drawable is loaded; Magic Themer reads the launcher icon resource directly instead. Confirmed on a Magic V5 with a custom theme applied.
- The toolbar and pack card scroll away with the lists and the tabs stay pinned, so far more apps fit on screen. App rows are more compact: the status badge and package name share a line. **Choose pack** and **Open .hnt** appear until a source is chosen; afterwards the pack card changes the pack and **Open theme file** is in the menu.
- New **Settings**: show original icons, a designer credit for new themes, and version, license and source information.
- The **Theme** tab is grouped into **Details**, **Icons** and **File**, with shorter explanations.
- New themes are named after the selected pack until you type your own name; switching packs renames them too.
- **Designer** defaults to the credit set in **Settings**, else the phone's name from Settings → About phone, else its model. Imported themes keep their designer.
- Release builds are shrunk with R8 (about 1.6 MB) and omit Google's dependency metadata block.

## 0.6.0

- Optimized launcher icon with a dedicated monochrome version; the original SVG is kept in `artwork/launcher/`.
- New exports use the tested wallpaper-free layout. Imported theme modules are still preserved.
- When the storage provider supports renaming, saves write under a temporary name, verify the bytes, then rename to the chosen `.hnt`/`.hwt` name and verify again. Providers without rename support keep the verified direct save.
- The save dialog and apply guide explain the Themes force-stop workaround. **App info** opens the system screen to force-stop Themes.

## 0.5.0

- Exports gained folder records, real timestamps and a member order matching known-working themes. A blank description is omitted.
- Choosing a pack replaces an untouched default theme name with the pack's name.
- Apps without matching artwork get suggestions for their kind (music, video, games, transport, maps, photos, chat, browser, mail, money, shopping, food, news and reading, notes, files, health, weather, travel and tools). The kind comes from the app's name and package words, its declared Android category, and whether it plays video or audio. Name and mapping matches always rank first.
- **HONOR can't theme** marks builds whose icon resources are named differently from their installed package (for example DroidDeck's renamed variants); HONOR never applies a theme icon to them.
- Search ranks best matches first and tolerates a small typo, joined or split words and initials. Artwork is also found by the apps a pack maps it to. Wide and unfolded screens show more columns.

## 0.4.0

- Saving an imported theme without edits produces a byte-identical copy. Metadata edits replace only the requested XML values.
- Unchanged ZIP members keep their original compressed bytes, headers, attributes and comments. Changed members carry complete local CRC and size fields without data descriptors.
- Editing icons in an imported theme keeps the author's previews.
- Saves are read back and checked against the working export's length and SHA-256 before success is reported. The save dialog shows the actual filename and warns about an unexpected extension.

## 0.3.0

- New exports use `HwTheme` version 12 metadata, an empty unlock declaration and 720×1280 previews.
- **All / Needs icon / Customized** filters with counts and status badges.
- Ranked offline icon suggestions with thumbnails and match reasons.
- Imports support larger themes and HONOR's flat launcher aliases such as `:CAMERA.png`.
- **Repair theme compatibility** for older minimal Magic Themer exports.
- Active edits and pending saves use private working storage, so Android cache eviction cannot discard them.

## 0.2.0 and earlier

- Icon pack discovery through common launcher intents; appfilter and drawable.xml parsing from XML, raw resources or assets.
- Bitmap, vector and adaptive drawables rendered as 192 px PNGs.
- `.hnt` and `.hwt` export through Android's file picker; editing of ordinary existing theme ZIPs as a new copy.
