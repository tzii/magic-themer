# AGENTS.md — Magic Themer

Offline, open-source (GPL-3.0) Android app (Kotlin, native Material 3 Views, R8-shrunk) that converts installed Android icon packs into HONOR / MagicOS `.hnt`/`.hwt` icon themes and edits existing local `.hnt` archives non-destructively.

## Repository Layout

- `app/` — Android app (`applicationId = "com.tzii.magicthemer"`, Kotlin namespace `dev.magicthemer`, `minSdk = 26`, `compileSdk/targetSdk = 37`, Material 3 Views in `MainActivity.kt` + `ui/`, pack parsing in `icons/`, ZIP & `.hnt` archive engine in `theme/`).
- `qa/iconpack/` — Original synthetic icon-pack fixture (`:qa:iconpack`, `dev.magicthemer.fixture`) used by emulator QA scripts; never bundled in the release APK.
- `qa/` — Python QA drivers, archive verifiers, golden comparator, real-pack corpus benchmark, and MagicOS device harnesses.
- `docs/` — Project showcase website (`index.html`, `styles.css`, `script.js` served via GitHub Pages), ground-truth MagicOS research (`RESEARCH.md`), F-Droid reproducible build recipe (`FDROID.md`), and release/validation docs (`RELEASING.md`, `VALIDATION.md`).
- `fastlane/metadata/android/` — English (`en-US`) and Italian (`it-IT`) store listings and changelogs.

## Build, Test, and Lint Commands

Requirements: JDK 17+ (CI uses Temurin 21; Android Studio JBR works) and Android SDK Platform 37. On low-RAM laptops, pass `--no-daemon` and avoid parallel Gradle invocations.

```powershell
# Windows (PowerShell)
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleRelease :qa:iconpack:assembleDebug
```

```bash
# macOS / Linux / CI
./gradlew --stacktrace :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleRelease :qa:iconpack:assembleDebug
```

- Single JVM test class: `./gradlew :app:testDebugUnitTest --tests dev.magicthemer.theme.ThemeArchiveTest`
- Without `keystore.properties` (ignored by Git), `:app:assembleRelease` produces an unsigned R8-shrunk APK to verify minification/shrinking.

## HONOR MagicOS Loader Invariants (`docs/RESEARCH.md`)

Do not break these device-verified MagicOS 11 (`MBH-N49`, Android 17 / SDK 37) invariants:

1. **Archive container & limits (`ThemeZip`, `ThemeArchive`, `ThemeEditor`):**
   - Outer ZIP: `<= 3,000` entries; `description.xml < 1 MiB`; total installed theme `<= 300 MiB` (app enforces `280 MiB` input / `512 MiB` expanded / `220 MiB` raw icon budget).
   - Inner extensionless `icons` ZIP: `<= 20,000` entries (app reserves headroom for fallback + calendar entries).
   - Required outer entries for **Customize → Icons**: `description.xml`, `icons`, `preview/preview_icons_0.jpg` (plus `preview/preview_unlock_0.jpg`, `preview/icon_small.jpg`, `unlock/theme.xml`, and STORED directory records). Wallpaper and system modules are optional.
   - New exports and changed entries must write complete local headers (known CRC and sizes, no streaming data descriptors); untouched records in edited themes are raw-copied byte-for-byte.
   - Never reject valid root launcher aliases matching `:[A-Z_]+.png`, and always reject path traversal (`../`, `\`, control chars, duplicate entries).
2. **`description.xml` identity, version bumps, and update filenames:**
   - Local themes deduplicate by `(subType, title, designer)`. `<version>` compares up to 3 dot-separated integers (`major.minor.patch`).
   - Re-exporting an updated theme with the same `(title, designer)` **must** bump `<version>` **and** write to a **new filename** (`ThemeDynamicAssets.updateFilenameStem`). Importing a higher version at the old path causes HONOR Themes to delete the new file.
   - Keep XML text nodes `<= 5,000` chars (strictly validated; DTD/entities rejected).
3. **Filename sanitization (`ThemeDynamicAssets.sanitizeHonorFilenameStem`):**
   - Filename stems before `.hnt`/`.hwt` must use only `[0-9A-Za-z_ ]`; hyphens, parentheses, or other punctuation cause HONOR Themes to overwrite `packageName` with `<timestamp>.hwt`.
4. **No-force-stop discovery (`MainActivity.openThemes`):**
   - HONOR Themes has no `FileObserver` or `MediaStore` scan hook. Launching `com.hihonor.android.thememanager/.PageActivity` with `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TASK` triggers `startScanThemeTask()` cleanly without force-stopping Themes.
5. **Framework icon exclusions & lookup:**
   - `HwThemeManagerImpl.updateIconCache` skips apps whose `resources.arsc` package differs from the installed package name and any package/activity containing `"shortcut"` or `".cts"` (barring framework allowlists). Keep these flagged under **HONOR can't theme**.
   - Lookup order inside `icons`: `<activity>/foreground+background` → `<package>/foreground+background` → `<activity>.png` (when activity declares own icon) → `<aliasedPackage>.png` (inactive on EEA MagicOS 11 because `HnResourceMap.json` is absent) → `<package>.png`.
6. **Fallback styling & live calendar (`ThemeDynamicAssets`):**
   - `icon_mask.png` uses DST_IN (opaque keeps, transparent clips — inverse of ADW/Nova DST_OUT `<iconmask>`).
   - `icon_border.png` **must** be present (non-blank; use `minimalInvisibleBorderPixels` if pack lacks `<iconupon>`) or `HwResourcesImpl.getAllBgImage()` silently ignores `icon_background_*.png`.
   - **Icon shape:** without `icon_masks/`, HONOR draws flat `<package>.png` icons exactly as supplied, so `IconShaper` bakes the shape into every PNG and `icon_mask.png`. With `icon_masks/` (enables HONOR Themes' **Icon rounding** slider) HONOR also clips flat icons, so those PNGs **must** be square and opaque, and all four levels in `icons_config.xml` must exist. Never combine baked shapes with `icon_masks/`.
   - **Dark mode:** theme icons have no night variant on MagicOS 11 (`docs/RESEARCH.md` §6). Never claim that light/dark system icons switch automatically.
   - Live calendar prefers the pack's exact 31 sprites (`dynamic_icons/com.android.calendar/calendar1.png`..`calendar31.png`) without `ic_calendar_background.png`/`calendar_background.png` so HONOR's `DynamicIconDrawer` renders authentic artwork with zero text collision. Packs with fewer than 31 valid day drawables fall back to reconstructed `ic_calendar_background.png` + `calendar_background.png` plus a minimal `com.hihonor.android.launcher` color module.

## QA Harnesses (`qa/`)

- **Emulator UI suites** (require `emulator-*` serial, debug APK, and `:qa:iconpack:assembleDebug`):
  - Standalone suites: `qa/smoke_test.py` (empty state, pack load, gallery, assignment persistence, whole-pack vs installed-only export, non-destructive `.hnt` edit/merge, wide dark mode), `qa/missing_apps_test.py`, `qa/discovery_runtime_test.py`, `qa/new_export_test.py`, `qa/update_theme_test.py`, `qa/packaging_runtime_test.py`, `qa/preview_refresh_test.py`, `qa/migration_test.py`, `qa/user_theme_runtime_test.py`, `qa/icon_style_test.py` (shapes, HONOR rounding levels, light/dark system icons; needs Pillow), `qa/ai_share_test.py` (batch AI share round trip through the fixture's stand-in AI app).
  - Continuation suites (must run after a completed `qa/smoke_test.py` session — they fail on a clean app): `qa/fold_export_test.py`, `qa/library_runtime_test.py`, `qa/rotation_test.py`.
  - **UI contract warning:** `qa/ui_driver.py` and the scripts above locate controls via exact visible text / `content-desc` (e.g. `Choose pack`, `Change`, `Save theme`, `Save theme copy`, `Needs icon`, `Customized`, `Whole icon pack`, `Apply whole pack to theme`, `, <package>` in row `content-desc`). Update scripts if renaming these strings.
- **Offline archive & corpus verification:**
  - `qa/golden_compare.py` — compares exported `.hnt` archives against built-in MagicOS `.hwt` themes (`192×192` non-blank PNGs, zero data descriptors, 31 calendar sprites).
  - `qa/corpus_benchmark.py` — runs `CorpusBenchmarkTest` via Gradle (`-Dmagicthemer.corpusDir=...`) across real icon-pack APKs.
- **Real-hardware MagicOS harnesses (ADB on physical HONOR phone):**
  - `qa/discovery_test.py` — verifies consecutive no-force-stop theme indexing on warm HONOR Themes PID.
  - `qa/coverage_test.py` — verifies dual-display (cover + unfolded) icon coverage and generates contact sheets.

## Reproducible Build & Privacy Rules (`docs/FDROID.md`, `docs/RELEASING.md`)

- **Zero `INTERNET` permission:** Never add `android.permission.INTERNET`, telemetry, analytics, crash reporters, or remote fetches. Verify with `aapt2 dump permissions <apk>` (only AndroidX's private `com.tzii.magicthemer.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` is allowed).
- **Reproducible release APKs (`app/build.gradle.kts`):**
  - Keep `dependenciesInfo { includeInApk = false; includeInBundle = false }` and `buildTypes.release { vcsInfo { include = false } }`.
  - Never embed build timestamps, random UUIDs, or host paths into `BuildConfig`, manifests, or resources.
  - Verify determinism with two clean, uncached builds producing identical SHA-256 hashes (also keeps signing credentials out of `.gradle/configuration-cache`):
    `./gradlew --no-build-cache --no-configuration-cache --rerun-tasks :app:clean :app:assembleRelease`
- **Signing & localization:**
  - Keep `keystore.properties` and keystores out of Git. Future public releases must keep `applicationId = "com.tzii.magicthemer"` and the permanent signing certificate (`8f4e78877186c72e128376d60e231aa108ba8009ad59a44b534fc29216b9e460`).
  - Keep `app/src/main/res/values/strings.xml` and `app/src/main/res/values-it/strings.xml` synchronized.
