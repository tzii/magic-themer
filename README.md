<div align="center">

<img src="docs/images/icon-256.png" width="96" height="96" alt="Magic Themer icon">

# Magic Themer

**Turn the Android icon packs you already have into HONOR / MagicOS icon themes.**  
Free, offline, and open source — no ads, accounts, analytics, or network access.

[**Project Website**](https://tzii.github.io/magic-themer/) · [**Download APK (v0.10.0)**](https://github.com/tzii/magic-themer/releases/latest) · [**Changelog**](CHANGELOG.md) · [**F-Droid / Reproducible Build**](docs/FDROID.md) · [**GNU GPL v3.0**](LICENSE)

[![CI](https://github.com/tzii/magic-themer/actions/workflows/ci.yml/badge.svg)](https://github.com/tzii/magic-themer/actions/workflows/ci.yml)

<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.tzii.magicthemer%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Ftzii%2Fmagic-themer%22%2C%22author%22%3A%22tzii%22%2C%22name%22%3A%22Magic%20Themer%22%7D"><img src="docs/images/badges/obtainium.png" alt="Get it on Obtainium" height="48"></a>

</div>

---

HONOR Themes doesn't support third-party icon packs. **Magic Themer** reads an installed pack, helps you fill gaps and pick alternatives app by app, and saves a real `.hnt` theme you apply straight through HONOR Themes → **Customize → Icons**. It can also edit the icons and metadata of an existing local theme while preserving its other modules and always saving a new copy.

## Real phone results & live demo

| Before (Stock MagicOS) | After (Arcticons via Magic Themer) | Filling a gap in seconds |
| :---: | :---: | :---: |
| <img src="docs/images/honor-before.webp" width="230" alt="HONOR Magic V5 home screen before theming with stock MagicOS icons"> | <img src="docs/images/honor-after.webp" width="230" alt="Same HONOR Magic V5 home screen after applying an Arcticons theme built with Magic Themer"> | <img src="docs/images/fill-gap.gif" width="230" alt="Screen recording of tapping an uncovered app, picking a suggested icon, and marking it Customized"> |

<p align="center">
  <sub>Captured on an <b>HONOR Magic V5 (MagicOS 10)</b> with the open-source Arcticons pack — no third-party launcher needed.<br>Try the interactive before/after slider and walkthrough on the <a href="https://tzii.github.io/magic-themer/">project website</a>.</sub>
</p>

## Inside the app

| Original icons & live matching | Installed pack picker | SHA-256 verified save | Foldable & dark mode |
| :---: | :---: | :---: | :---: |
| <img src="docs/images/original-on.webp" width="190" alt="Apps tab with Original icons switched on and 15,476 Arcticons icons loaded"> | <img src="docs/images/pack-picker.webp" width="190" alt="Choose icon pack sheet listing installed packs on the phone"> | <img src="docs/images/saved.webp" width="190" alt="Theme saved dialog showing verified bytes, SHA-256 checksum, App info and Open Themes buttons"> | <img src="docs/images/foldable-dark.webp" width="250" alt="Pack icons tab on an unfolded foldable in dark mode showing six columns"> |

## Verified on real hardware & 30 real icon packs

Every claim below comes from repeatable measurement harnesses in [`qa/`](qa/) rather than emulator mocks:

| Check | Measured result | Harness |
| --- | --- | --- |
| **No-force-stop listing (MagicOS 11)** | **10 / 10** consecutive brand-new `.hnt` themes indexed in `2.52s–6.67s` while HONOR Themes stayed on warm PID `4280` | [`qa/discovery_test.py`](qa/discovery_test.py) |
| **30-pack real corpus (6 paid + 24 FOSS)** | **30 / 30** packs, **0 crashes**, **185,377 / 185,377** exported PNGs verified `192×192` and non-blank (including all 5 Arcticons variants cleanly capped at 19,949 icons + 31 daily calendar sprites under HONOR's verified 20,000-entry limit, and Cuscon at 6,951 apps + 31 daily sprites) | [`qa/corpus_benchmark.py`](qa/corpus_benchmark.py) |
| **Dual-display coverage, post-reboot (Magic V5)** | **Cover (`1060×2376`):** **111 / 111 (100.0%)**; **Unfolded inner (`2172×2352`):** **104 / 106 (98.1%)** automated (visually 100% including live calendar day rollover `13 → 14`); both visual contact sheets audited | [`qa/coverage_test.py`](qa/coverage_test.py) |
| **Golden comparison vs built-in `.hwt`** | **0 FAIL / 0 WARN**, `5,084 / 5,084` PNGs `192×192`, `0` blank/corrupt PNGs, `0` ZIP data descriptors, `31` daily calendar sprites (`calendar1..31.png`) | [`qa/golden_compare.py`](qa/golden_compare.py) |
| **Reproducible release APK** | Two clean `:app:assembleRelease` builds produced byte-identical APKs (`2,119,330` bytes for `v0.9.0`; `1,994,410` bytes for `v0.8.1`; `vcsInfo` and `dependenciesInfo` disabled; zero `INTERNET` permission) | [`docs/FDROID.md`](docs/FDROID.md) |

## Features

- **Reads your installed packs** — supports common Android launcher formats (Nova, ADW, Lawnchair, Smart Launcher, and others) up to HONOR's 20,000-icon limit / 220 MiB per export without crashing on massive packs like Arcticons or Cuscon (automatically prioritizing installed apps and custom picks first).
- **No force-stop on MagicOS 11** — **Open Themes** launches `com.hihonor.android.thememanager/.PageActivity` with `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TASK`, triggering HONOR's built-in local theme scan automatically (10/10 verified on Magic V5).
- **Whole pack or installed apps only** — prioritizes installed apps and custom picks first, then exports every remaining package the pack maps.
- **Icon shape & roundness** — cuts every icon, and apps the theme doesn't cover, to a squircle, rounded square (with adjustable corners), circle or teardrop. Rounded squares can also stay adjustable with HONOR Themes' own **Icon rounding** slider.
- **Light or dark HONOR system apps** — redraws the phone's own system icons as a matching set. MagicOS can't switch a theme's icons with dark mode, so save one theme of each.
- **Style unmatched apps & live per-day calendar** — exports non-blank fallback masks, backgrounds, and overlays (`icon_mask.png`, `icon_background_*.png`, `icon_border.png`) plus the pack's exact 31 daily calendar icons (`dynamic_icons/com.android.calendar/calendar1.png`…`calendar31.png`) so HONOR Calendar automatically displays the pack's real artwork for today's date (even on frameless line-art packs like Arcticons).
- **Smart gap filling & icon requests** — **Needs icon** lists uncovered apps, suggests matching icons by name or category, and lets you share the remaining list as a ready-to-send icon request for pack authors.
- **Custom image icons & auto-match pack sizing** — pick any image or share it straight into Magic Themer, adjust shape, fit/fill, scale (1% steps), solid background removal, and empty padding trim, or auto-match the active pack's optical fill and framing.
- **Ask AI & bulk gap filling** — generate an offline style reference sheet and tailored prompt for Gemini, ChatGPT, and other assistants (still zero internet permission), slice 2×2 / 3×3 batch grids automatically, import multiple images via picker or share sheet with offline filename matching, and reuse per-pack style presets with **Use & next**.
- **Save folder, Saved themes & wallpapers** — save straight into `HONOR/Themes` in one tap, revisit any saved theme with **Edit again** (with pack update badges), and optionally add home/lock wallpapers from your installed packs or photos.
- **Original icons toggle** — preview each app's real icon instead of your currently active theme's icon so you can see what a theme actually covers.
- **Forgiving search** — searches across apps and pack artwork even with typos, split words, or initials.
- **Non-destructive `.hnt` editing** — opens existing ordinary `.hnt` themes to edit icons, name, designer, and description while keeping wallpapers, fonts, and other modules intact. Saves a new copy of themes from elsewhere; for themes you made with Magic Themer, it offers to update them instead. File names are HONOR-safe (`[0-9A-Za-z_ ]`), and updates raise the version so HONOR Themes refreshes.
- **Config-change resilient exports** — retained `MainViewModel` state keeps active exports, imports, saves, and pending folder-replace prompts alive across folding/unfolding, dark mode, rotation, font scale, and locale changes.
- **In-app "Report result" (zero telemetry)** — generates a transparent plain-text compatibility report you review and choose to copy, share, or open as a prefilled GitHub issue.
- **Review icon changes** — use **Saved themes → Edit again → Save theme**, or apply a pack to an opened theme and save a copy. Compare static package icons side by side for installed apps and saved picks. **Keep my picks** starts on for known choices, including ones whose original image or drawable disappeared. Turn it off to preview the current sources. **Save separately** gives the copy its own name. If the verified file is inaccessible, the app explains why it cannot compare the icons.
- **Verified exports & honest limits** — reads saved themes back to verify byte length and SHA-256 checksum; flags builds HONOR cannot theme (renamed `resources.arsc` packages and `shortcut`/`.cts` exclusions).
- **Adaptive, multilingual & private** — English and Italian translations, light and dark themes, responsive layouts for foldables, tablets, and landscape, ~2.1 MB APK, zero internet permission.

## Install

1. Install via **[Obtainium](https://github.com/ImranR98/Obtainium)** (tap the badge above to track GitHub Releases and get automatic updates) or download the latest APK and `.sha256` checksum from [**Releases**](https://github.com/tzii/magic-themer/releases/latest) (requires **Android 8.0+**).
   - **F-Droid:** reproducible build recipe lives in [`docs/FDROID.md`](docs/FDROID.md), with English/Italian store metadata in `fastlane/metadata/android/`.
2. Install any icon packs from Google Play as usual. Magic Themer only reads packs already on your phone; it does not download or unlock paid packs.

> [!NOTE]
> **Upgrading from v0.7.0 or earlier:** From v0.7.1, the Android application ID is `com.tzii.magicthemer`. Android installs it alongside the older `dev.magicthemer` app so both can coexist. Export any themes you want to keep from the old app, then open them in the new one. Saved settings and assignments do not transfer automatically. Public releases continue to use the same permanent signing key.

## Make a theme

1. Tap **Choose pack** and pick an installed icon pack.
2. In **Apps**, use **Needs icon** to spot gaps. Tap an app to choose a suggested icon, search the pack, or use **Pick image** / **Ask AI** to supply a custom icon — or use **Pick multiple** to import and auto-match several images at once. **Pack icons** browses all artwork in the pack, including alternatives.
3. In **Theme**, check the name, designer, and description. Keep **Whole icon pack** on to include apps you haven't installed yet, or turn it off to export installed apps only.
4. Tap **Save theme** and save into internal storage → `HONOR/Themes` (or set `HONOR/Themes` once in **Settings → Save folder**).
5. Tap **Open Themes** in Magic Themer — on MagicOS 11 this refreshes the local theme list automatically without force-stopping Themes — then open **Me → My downloads → Customize → Icons** and apply your theme.

> [!TIP]
> **Older MagicOS / EMUI build not showing a new theme?** Tap **App info** in the save dialog, choose **Force stop**, then reopen Themes.

### Edit an existing theme

Use **Open .hnt** (or **Open theme file** in the menu). Selecting an icon pack doesn't change an imported theme until you assign icons or tap **Apply whole pack to theme**. For themes from elsewhere, saving creates a new file; give it a new theme name to keep both, because HONOR Themes may delete the earlier file when a newer one has the same name. If you made the theme with Magic Themer, saving under the same name asks whether to update it or save a separate theme.

### Recover an interrupted overwrite

If a save fails, Magic Themer tries to restore and verify the original contents. If you see a recovery notice, open **Settings → Recover original**, choose the earlier file by name and date, and save it under a new name. The private copy stays on this device until the new file passes verification. Recover it before clearing app data or uninstalling Magic Themer.

## Compatibility & limitations

- Ground-truth loader behavior and live tests verified on **HONOR Magic V5, MagicOS 11.0.0.136 (EEA / Android 17)** (previously also tested on MagicOS 10.0.0.168 EU). Community device reports across more HONOR models are welcome via **Menu → Report result** (no telemetry; you review and send the report yourself).
- Icons are exported as non-blank `192 × 192` px PNGs. Pack fallback masks/backgrounds and live calendar icons can be toggled in the **Theme** tab; dynamic clocks are exported as static icons.
- Apps installed *after* a theme is applied keep their stock icon until you re-apply the theme in HONOR Themes. Open a saved theme to see recent installs based on their first install date. Magic Themer knows when it saved the file, but cannot tell when it was applied.
- HONOR's framework (`HwThemeManagerImpl.updateIconCache`) skips apps whose `resources.arsc` package differs from their installed package name, and any package/activity name containing `"shortcut"` or `".cts"`. Magic Themer flags these under **HONOR can't theme**.
- HONOR themes one icon per app package, so apps with multiple launcher activities share one icon.
- New fonts, lock screens, and system UI can't be created; imported ones are preserved when editing an existing theme.
- Encrypted, signed, or otherwise unusual theme formats aren't supported.
- Icon artwork belongs to its creators. Keep themes made from packs for personal use unless the pack's author allows sharing.

## Build from source

Requirements: **Android SDK Platform 37** and **JDK 17+** (Android Studio's bundled JBR works).

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

On macOS or Linux, run `./gradlew` with the same tasks. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

[GitHub Actions](https://github.com/tzii/magic-themer/actions/workflows/ci.yml) runs these tasks, an unsigned R8 release build and the `:qa:iconpack` fixture build on every pull request and every push to `main`. Each run keeps its debug APK and test and lint reports as artifacts for 14 days. That APK is signed with the runner's throwaway debug key, so it can't update a debug build installed from your own machine; uninstall that one first.

For a signed release build, copy `keystore.properties.example` to `keystore.properties`, fill it in, and run `:app:assembleRelease`. Without that file the release APK is left unsigned. Keystores and `keystore.properties` are ignored by Git.

### Documentation

- [Project website](https://tzii.github.io/magic-themer/) (`docs/index.html`)
- [Publishing & release verification](docs/RELEASING.md)
- [Validation procedure](docs/VALIDATION.md) (`:qa:iconpack` is an original synthetic pack used for emulator tests, not bundled in the app)
- [HONOR theme format & engine research](docs/RESEARCH.md)

## License

Magic Themer is free software under the [GNU General Public License v3.0](LICENSE). See [CHANGELOG.md](CHANGELOG.md) for version history. Not affiliated with HONOR.
