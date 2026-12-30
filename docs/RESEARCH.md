# MagicOS icon-theme feasibility research

Research date: 7 October 2026. Target supplied by user: HONOR Magic V5, MagicOS **10.0.0.168**, EU.

## Conclusion

An independent local icon-pack-to-theme converter is feasible using ordinary Android APIs. The engineering path is: discover an installed pack → read its public resources and component mappings → choose one drawable per target package → rasterize icons → package a candidate HONOR theme → let the user import and apply its icons in HONOR Themes.

The user supplied a previously unlisted Magic Themer export and a working Peafowl theme from the target phone. On 25 October, the user confirmed listing after restart, followed by successful v0.5 icon application on both displays, unchanged wallpaper and expected persistence. The wallpaper-free A control also applies icons. A later export needed only force-stopping and reopening Themes to appear; Peafowl does not need that workaround on the same phone. Immediate discovery and the earlier edited-theme repairs remain separate checks. No target V5 was connected during development; the physical-device evidence comes from the user's reports and screenshots.

## Evidence and confidence

| Area | Finding | Confidence / source |
| --- | --- | --- |
| Target OS | The user's device runs 10.0.0.168 EU. HONOR's official MagicOS pages list the V5 among supported devices. | User confirmation; [HONOR MagicOS](https://www.honor.com/uk/magic-os/) |
| Competitor | Peafowl advertises MagicOS theme creation and importing icon packs. Its Play listing declares ads and in-app purchases. This provides feasibility evidence, not a specification we can copy. | [Peafowl publisher's Google Play listing](https://play.google.com/store/apps/details?id=h7.hamzio.emuithemeotg) |
| Local import | HONOR support documents `.hwt`/`.hnt` files in `HONOR/Themes`, My downloads, and separate icon customization. These instructions are not specific certification for 10.0.0.168 EU. | [HONOR support: third-party themes](https://www.honor.com/ru/support/content/ru-ru15829525/) |
| Icon format | The widely supported ADW format maps Android components to drawable names in appfilter.xml. The file can live under res/xml, res/raw or assets. | [Kvaesitso developer documentation](https://kvaesitso.mm20.de/docs/developer-guide/integrations/icon-packs) |
| Resource access | PackageManager can obtain an installed app's Resources; loading APK executable code is unnecessary. | [Android PackageManager](https://developer.android.com/reference/android/content/pm/PackageManager#getResourcesForApplication(java.lang.String)) |
| Package discovery | Android 11+ filters package queries; declare matching launcher/icon-pack intents in `<queries>`. Broad QUERY_ALL_PACKAGES is unnecessary for the prototype. | [Android package visibility](https://developer.android.com/training/package-visibility/declaring) |
| Storage | The user can choose an export file with ACTION_CREATE_DOCUMENT without general storage permission. Android/data and Android/obb are restricted through SAF on Android 11+. | [Android shared document storage](https://developer.android.com/training/data-storage/shared/documents-files) |
| Theme container | An authored Huawei-to-HONOR converter uses an outer ZIP, an extensionless inner icons ZIP, package-named PNGs and description.xml metadata. This is evidence of existing practice, not an official guarantee of the generated minimal profile. | [Converter repository](https://github.com/buergerr/Huawei-To-Honor-Theme-Converter) |
| Official theme production | HONOR publishes theme component standards, HNT submission requirements, image dimensions and template tooling. English documentation includes older specifications, so OS number must not be treated as a theme schema version. | [HONOR Developers theme standards](https://developer.honor.com/en/doc/guides/100794) |

## Android implementation

The app queries explicit icon-pack action/category signatures plus normal launcher activities. It reads pack resources using `getResourcesForApplication` and never requests code-loading flags. It resolves each drawable by resource name and draws it to a transparent bitmap. This accommodates vector and adaptive resources without extracting or redistributing the pack's APK.

The parser normalizes short Android activity names and preserves mappings for apps absent from the phone. When a pack has several entries for one package, the current launch activity takes precedence; otherwise a representative mapping is selected. Users can override that choice locally. v0.2 defaults to the full mapped pack, including uninstalled apps; installed-app-only export remains an option. The exporter reports missing drawable resources instead of emitting blank replacements.

v0.2 also reads drawable.xml catalogues and merges their artwork names with mapped drawable names. Alternatives are selectable for manual assignments; they are not fabricated app/package mappings. Catalogue-only packs can be browsed and assigned manually. This is the supported catalogue, not exhaustive reflection over every drawable resource in an APK.

Background work avoids rendering the entire pack for a preview. Visual lists use recycled cells and bounded on-demand thumbnails. Export allocates one rendered bitmap at a time, recycles it after PNG encoding and enforces a total byte budget. Text XML rejects DTD/entity declarations, and exported names are validated. Tests inspect real generated archives rather than only checking string assembly. Actual v0.2 test results belong in [VALIDATION.md](VALIDATION.md).

## Candidate archive profile

The writer creates an outer theme ZIP containing `description.xml`, an extensionless `icons` ZIP, an empty `unlock/theme.xml` declaration and generated preview JPEGs. The inner ZIP contains `com.example.app.png` files at its root. v0.5 also included generated wallpaper and directory records. After the wallpaper-free A control was confirmed to apply icons, v0.6 stopped generating wallpaper while retaining the directory records, order and timestamps. New exports do not bundle font or system UI artwork; the editor preserves existing modules from imported files.

v0.3 uses `HwTheme` version `12` for both extension choices, with title/title-cn, author/designer and Default font declarations. The `.hwt` option changes the extension, not the metadata profile. Ordinary imported themes preserve their original profile. A narrow opt-in repair upgrades recognizable older minimal Magic Themer `HnTheme` version `8.0.0` exports.

The app now generates 720×1280 JPEGs under `preview/icon_small.jpg`, `preview/preview_icons_0.jpg` and `preview/preview_unlock_0.jpg`, matching the dimensions and paths in the working sample. The official [standard example ZIP](https://contentplatform-drcn.hihonorcdn.com/developerPlatform/HONOR_Themes_standard_case/HONOR_Themes_standard_case.zip) was located during initial research, but its download stalled; its contents were not inspected or included.

### Supplied working and rejected themes

The user's `My Magic Icons.hnt` contains four outer entries, 7,404 flat package icons, `HnTheme` version `8.0.0` and two differently sized previews. The user's accepted `chicv6.hnt` contains 143 outer entries, `HwTheme` version `12`, an empty unlock declaration, three 720×1280 previews and additional wallpaper/system modules. Its 7,438 inner entries include flat launcher aliases such as `:CAMERA.png`, dynamic calendar assets and an icon mask. The ordinary nested ZIP layout and package PNG naming match in both files.

These differences support correcting the metadata/previews and using the working file as an editing base. They do **not** prove which individual field made the old export invisible, or that a minimal file will be accepted without the extra system modules. ZIP header flags also differ; no evidence establishes that they are significant.

The working file is 96,706,683 bytes. Its combined expanded outer and inner members total 169,469,602 bytes, exceeding the old 128 MiB aggregate budget. Its valid flat colon aliases were also rejected by the old path validator. v0.3 increases file-backed limits and allows the exact `:[A-Z_]+.png` root alias form; other colon paths, drive paths and traversal remain rejected.

`qa/compare_user_themes.py` creates a personal repaired copy from the supplied working base. It replaces 7,404 matching/additional package PNGs from the failed export, preserves all other inner entries and every unrelated outer module, changes title/title-cn and preserves author/designer credits. Streamed digest/content checks confirm preservation and unchanged source files. The repaired output is user data, not an APK asset. Reports remain locally under ignored `qa/output/v3/`.

No third-party theme artwork, Peafowl assets or implementation code is included. The QA pack consists of original simple vector tiles.

## v0.2 existing-theme editing

The editor opens an app-owned private working copy of an ordinary local ZIP theme. Active input, inner ZIPs and pending saves use `filesDir/theme-work`, rather than evictable Android cache storage. The real 96.7 MB sample exposed source-file eviction on a nearly full emulator; small fixtures had not exercised this failure. Existing cache-based sessions migrate when their files still exist. The editor requires supported `HnTheme` or `HwTheme` description.xml metadata and an extensionless icons ZIP. It recognizes static PNGs whose filenames represent Android packages, including package icons inside nested directories. Existing packages with several matching paths have all those paths updated when replaced.

Editable fields are title, designer and description (`briefInfo`/`briefinfo`). Static package icons can be replaced, added or removed; the writer also supports replacing the entire static package icon set. Unrelated metadata nodes and unchanged archive-member contents are preserved. New output is saved separately; the source selected by the user is not edited in place.

The UI keeps choosing a pack separate from applying it to an imported theme. Individual assignments change selected apps; **Apply whole pack to theme** merges the chosen mappings and retains uncovered imported icons by default. **Replace existing icon set** opts into removing the original static package PNG set. **Use original** removes an app's custom icon, while **Reset** returns to the imported icon or pack default.

Preservation concerns member contents, not byte-for-byte identity of the outer ZIP or original XML formatting. Theme signatures, encrypted formats and importer-specific constraints are not validated by this editor. Preserving an existing module does not imply the app can author its system, wallpaper, font or lock-screen behavior. Output still requires testing on MagicOS 10.0.0.168 EU.

The implementation validates archive paths, duplicate members, CRCs, metadata structure and byte budgets without extracting paths to shared storage. v0.3 allows 256 MiB input archives, 512 MiB aggregate expanded data, 128 MiB individual members, 1 MiB metadata and 512 KiB imported package PNGs. These checks bound local processing; they are not a claim of HONOR format certification.

## v0.3 missing apps and suggestions

Resource names are checked when pack metadata loads, without decoding every icon. Apps with no mapping, missing artwork, intentionally removed icons or observed decode failures appear under **Needs icon**. Valid retained imported icons remain themed when a failed replacement is skipped. **Customized** identifies usable manual assignments. These labels describe the editor's pending export, not the phone's currently applied theme.

Suggestions use a background-built offline index of pack mappings, launcher activities, artwork names, app labels, exact known app aliases and meaningful package words. Queries return at most 12 ranked candidates with reasons, excluding known missing resources. They require the user to tap an icon; there is no automatic assignment or network request. Searchable full-pack artwork remains available when the index finds no close match.

## Applying and storage

The app exports through Android's system file picker. The user should choose `HONOR/Themes` or copy there with the phone's Files app, then select the icons in HONOR Themes. The app can open the Themes launcher activity, but no documented public third-party direct-apply API was found.

Some community reports describe a Themes app's private Android/data download directory. That path is not a valid general-purpose export destination for a normal modern Android app. This prototype does not promise access to it. If the EU importer only scans private files and offers no supported import route, that is a device compatibility blocker to document rather than conceal.

## Build decisions

The initial v0.1–v0.2 scaffold used SDK 36, Gradle 9.4.0 and AGP 9.1.0 *(superseded in v0.8.0 by Gradle 9.9.2, AGP 9.5.3, Kotlin 2.4.21, Material Components 1.14.0, and SDK 37; see [docs/FDROID.md](FDROID.md) and [CHANGELOG.md](../CHANGELOG.md))*. v0.2 uses native Material Components views with Material 3 DayNight styling, AppCompat and RecyclerView, rather than Compose. Material Components 1.13.0 and RecyclerView 1.4.0 were pinned cached dependencies in v0.2. A Kotlin 2.3.21 buildscript runtime override used a complete cached compiler after the default compiler download stalled. Google documents this override mechanism; this version combination went beyond JetBrains' fully tested matrix. The underlying toolchain built v0.1, while v0.2 validation was recorded separately. It was deliberately pinned rather than claiming those were the newest available versions. The official AGP release index listed 9.4.0 during the original research.

Relevant build references: [AGP 9.1 compatibility](https://developer.android.com/build/releases/agp-9-1-0-release-notes), [built-in Kotlin](https://developer.android.com/build/migrate-to-built-in-kotlin), [KGP runtime override](https://developer.android.com/build/releases/agp-9-0-0-release-notes#runtime_dependency_on_kotlin_gradle_plugin), [JetBrains tested matrix](https://kotlinlang.org/docs/gradle-configure-project.html), [Android 16 SDK setup](https://developer.android.com/about/versions/16/setup-sdk), [Gradle compatibility](https://docs.gradle.org/9.4.0/userguide/compatibility.html).

## 7 October follow-up: actual failed edited files

The new untouched `chicv6 (1).hnt` has the same SHA-256 as the earlier working file. Its 140 file entries use UTF-8 flags `0x0806`, complete local CRC/size fields and Unix attributes; three directory entries are STORED. The actual app-edited `chicv6-edited.hnt` has the same 143 outer names, but all are DEFLATED with flags `0x0808`, zero local CRC/sizes, data descriptors and missing Unix attributes. It also replaces two previews, adds an empty `briefInfo` and rewrites the nested ZIP. The artwork comparison finds six added package PNGs and no changed or removed original inner contents. `ChicIcons-edited.hnt` retains the older four-entry `HnTheme` 8.0.0 profile with designer `Simo`, which exposed a separate overly strict repair-recognition condition.

The [PKWARE ZIP specification](https://pkware.cachefly.net/webdocs/casestudies/APPNOTE.TXT) defines local and central headers and optional data descriptors. Both layouts are valid ordinary ZIP representations; the hypothesis that HONOR's importer rejects the app's streaming framing remains an inference from these files, not a documented HONOR requirement. v0.4 therefore preserves original compressed records and writes complete local headers for changed entries, with a title-only control and a six-addition repair to test separately on the phone. Existing nonempty XML formatting and untouched imported previews are retained. The actual edited full theme also keeps the internal title `chicv6`; an `-edited` filename does not create a distinct internal name. User testing on the Magic V5 later confirmed that MagicOS Themes hides edited copies that keep the same internal `<title>` as an already-listed theme; Magic Themer now prompts with an incremented copy name when saving edits to an imported theme whose title is unchanged.

## 8 October: icons the launcher leaves unthemed

The applied `chicthemer.hnt` (7,446 inner entries, all uniform 192 px RGBA PNGs) contains `com.antutu.benchmark.full.png`, and Magic Themer listed DroidDeck as themed. The phone still showed DroidDeck's own icon, without even the theme's `icon_mask.png`. Its entry position, size and PNG format match icons that do work, including entries appended at the end of the archive.

DroidDeck's GPL [release variants](https://github.com/Droid-Deck/DroidDeck) change only the manifest package after building. In `DroidDeck-0.3.1-antutu.apk` the manifest package is `com.antutu.benchmark.full`, while `resources.arsc` and the launcher activity remain `com.droiddeck.launcher`. Decompiled EMUI 11 framework sources ([HWFramework](https://github.com/dstmath/HWFramework), `HwThemeManagerImpl.updateIconCache` and `HwResourcesImpl.loadDrawable`) register a launcher icon as `iconId#installedPackage`, but theme it only when `iconId#getResourcePackageName(iconId)` is registered. The two keys never match for such builds, so neither a theme icon nor the mask is applied. When they match, the file is `<activity class>.png` if the launcher activity declares its own icon, falling back to `<resource package>.png`; existing activity entries such as `com.android.contacts.activities.DialtactsActivity.png` follow this rule.

MagicOS 10 is an EMUI descendant, and the unmasked DroidDeck icon is consistent with the same check; HONOR's current source is not public. Magic Themer now reads each launcher icon's resource package and labels mismatched builds **HONOR can't theme**. The standard `com.droiddeck.launcher` build can be themed. AOSP's [`PackageInfoUtils`](https://github.com/aosp-mirror/platform_frameworks_base/blob/main/services/core/java/com/android/server/pm/parsing/PackageInfoUtils.java) fills `ActivityInfo.enabled` from the manifest only, so app discovery no longer discards launcher aliases that are enabled at runtime and were previously absent from **Needs icon**.

## 25 October: new export absent, Peafowl export listed

A fresh v0.4 full-pack export (`enix Icons magic themer.hnt`, 5,021 icons) was absent from My downloads → Icons, while Peafowl's export of the same pack (`enixicon.hnt`) was listed. ZIP flags, compression, Unix attributes, 192 px RGBA icons, HwTheme 12 metadata and 720×1280 previews match. The differences are: Peafowl copies a complete base theme (wallpaper, unlock, 120+ system modules, `icon_mask.png`, flat aliases and dynamic calendar assets); it writes STORED folder records (`preview/`, `unlock/`, `wallpaper/`), real timestamps rather than 1980-01-01, previews first and description.xml next to icons, and no empty `briefInfo`. Our export also kept the default title `My Magic Icons`, the internal title of earlier rejected tests.

The [EMUI 8 theme specification](https://developer.huawei.com/consumer/en/doc/themes-specification8) lists wallpaper, icons, preview and description.xml as theme components, and community guides describe the same layout. Neither establishes what MagicOS 10 requires. v0.5 exports therefore add a generated dark wallpaper module, folder records, real timestamps and Peafowl's member order, omit a blank description and name new themes after the selected pack. Three local bisection files in `dist/import-tests/` use the failed export's icons: **A** packaging and title only, **B** A plus wallpaper (the v0.5 layout) and **C** Peafowl's archive with only icons and title replaced.

## 25 October follow-up: all controls listed after restart

The user reported that the themes were initially absent, then all appeared after restarting the V5. The HONOR Themes → My downloads → Icons screenshot shows **My Magic Icons**, **MT test A packaging**, **MT test B wallpaper**, **MT test C full base** and Peafowl's **enix icon**. The user identifies My Magic Icons as a new v0.5 APK export; it has the selection checkmark. The screenshot does not show the launcher, so it does not establish which app icons changed.

Inspection of the local controls confirms that A has eight outer entries and no wallpaper or full system modules; B has eleven entries including wallpaper; C retains the full 143-entry base. Their listing establishes that neither wallpaper nor the full base is necessary for listing these controls on this device. My Magic Icons also shows that the old default title is usable in this run. Directory records, timestamps and the other packaging changes were not isolated from one another.

The result is consistent with delayed theme discovery or indexing refreshed by restart. It does not prove the exact cache mechanism, that restart is always necessary, or that the original v0.4 export and earlier edited files would now be accepted. The previous wallpaper hypothesis is no longer supported as an explanation for missing listings.

Use the current v0.5 export as the working baseline and keep the exporter unchanged while checking actual icon application. Retain A/B/C and the Peafowl original locally as diagnostic evidence; they are not additional themes the user needs to maintain on the phone. A is a possible smaller export profile for a later application check. Do not adopt C's full third-party base as the app's export template.

## 25 October follow-up: icon application and force-stop refresh

The user confirms that My Magic Icons from v0.5 applies correctly on both displays, leaves wallpaper unchanged through icon customization, has useful recommendations for the missing-app examples, and persists as expected. The wallpaper-free A control also applies icons. Two supplied launcher screenshots show A and the user's v0.5 export with themed artwork. They are qualitative device evidence, not identical icon selections or an exhaustive comparison of every app.

For the later export, force-stopping HONOR Themes and reopening it made the theme appear in My downloads; reboot was unnecessary in that case. Peafowl exports appear without that workaround on the same phone. This separates valid archive/application behavior from stale discovery state.

The user then clarified that Peafowl uses Android's Save dialog outside the Themes folder; the user manually moves the completed file into `Honor/Themes`. The supplied screenshots show Peafowl's **Theme saved** instructions and **Open Themes App** button, then a new **test dialog** entry in HONOR Themes. This makes completed-file arrival a concrete difference from Magic Themer's direct save. It does not establish a special Peafowl import or refresh API.

With `ACTION_CREATE_DOCUMENT`, the selected `.hnt` exists before its contents are written. An observer could attempt to parse that empty/incomplete archive and retain a stale result. This is a hypothesis consistent with the reported direct-save versus manual-move behavior, not confirmed HONOR implementation evidence.

v0.6 uses the validated A layout and removes generated wallpaper from new exports. If the selected provider advertises `FLAG_SUPPORTS_RENAME`, the new destination is renamed to a temporary non-theme name before writing, closed and SHA-256 verified, then renamed to the selected final name and read back again for verification. The picker-created empty final document exists briefly before staging; the completed archive's final arrival is a rename. The app follows the new URI returned by [DocumentsContract.renameDocument](https://developer.android.com/reference/android/provider/DocumentsContract#renameDocument(android.content.ContentResolver,%20android.net.Uri,%20java.lang.String)), because the old URI may become invalid. Providers without rename support use the existing verified direct save. Failed saves attempt to remove only the newly created destination and retain the private working export for retry.

Whether that final rename causes the target HONOR Themes build to update its downloads list still requires a phone test. **Open Themes** remains a normal app launch. The save dialog and guide also link to Themes' system app-info screen for the confirmed manual Force stop workaround.

An extra media-scan broadcast was not added as a speculative fix. AOSP's [FileSystemProvider](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/master/core/java/com/android/internal/content/FileSystemProvider.java) already triggers scanning when a writable file descriptor closes. That is source evidence for the standard local provider, not proof of HONOR's implementation or Themes' private indexing behavior. [HONOR's older overseas testing guide](https://developer.honor.com/cn/kitdoc?category=content&docId=mobile1.md&kitId=11106&navigation=guides) documents a Themes app-specific destination, but does not document a normal third-party refresh API; the working user-selected shared folder remains the app's save route.

## Scope after the October device test

The October 2026 observations above were gathered without ADB access. The section below documents direct on-device inspection of the connected HONOR Magic V5 (`MBH-N49`, EEA build `MBH-N49 11.0.0.136(C430E5R2P1)`, Android 17 / SDK 37, MagicOS 11.0.0), replacing earlier hypotheses with verified loader behavior.

---

# MagicOS 11 ground-truth loader specification

Target device inspected over ADB: **HONOR Magic V5 (`MBH-N49`)**, build `11.0.0.136(C430E5R2P1)` (EEA / oversea), Android 17 (API 37).

Inspected on-device binaries and system themes (analyzed locally out-of-tree; no vendor code or assets are copied into this repository):
- HONOR Themes: `com.hihonor.android.thememanager` (`HnThemeManager.apk`)
- HONOR Home / Launcher: `com.hihonor.android.launcher` (`HnLauncher6.apk`)
- System server theme helper: `HnThemeAssetManager.apk` (`/system/priv-app/HnSystemServer/`)
- Framework & system services: `framework-magic.jar`, `services-magic.jar`, `framework.jar`, `/system/magic/base/themeframework/theme_resource_map.xml`
- Built-in system themes: `Crown.hwt`, `Earth.hwt`, `Rebirth.hwt` (`/product_h/region_comm/oversea/themes/`)

## 1. Archive container & validation

Verified in `com.hihonor.android.thememanager.common.l` (`ZipUtil`), `com.hihonor.android.thememanager.common.j` (`ThemeHelper`), and `services-magic.jar` `HwThemeInstaller`:

- **Extensions scanned:** `c.THEME_RES_SUFFIX` (`.hwt` and `.hnt`), matched case-insensitively after NFKC normalization (`j.getThemePaths` → `j.getThemePathsByDir` → `j.getDirThemePaths`).
- **Outer ZIP limits (`l.listAllZipFiles`, `l.isZipError`, `l.checkDescFileSize`, `HwThemeInstaller`):**
  - Path traversal check: any entry whose NFKC-normalized name contains `../` (`c.EXCLUDE_ENTRY`) rejects the archive (`l.isLegalZip`).
  - Outer entry cap: `3,000` entries (`l.listAllZipFiles`, `l.unZipFileToCache` when `z2 == false`, `l.unZipFileToDataSkin`).
  - Inner `icons` extraction cap: `20,000` entries (`l.unZipFileToCache` when `z2 == true`).
  - `description.xml` size cap: strictly `< 1,048,576` bytes (1 MiB) (`l.checkDescFileSize`).
  - Total theme install cap: `HwThemeInstaller.MAX_THEME_SIZE = 314,572,800` bytes (300 MiB).
- **Required top-level entries (`j.isValidThemeInfo`):**
  - Standard theme (`subType == 0`, non-preset): MUST contain both `preview` and `icons` (`l.hasEntry(path, "preview")` and `l.hasEntry(path, "icons")`). Wallpaper, fonts, lockscreen, and system UI modules are **not** required.
  - Standalone icon pack (`subType == 91`): MUST contain both `preview` and `icons`.
  - Widget (`subType == 90`): `preview` + `theme-widget`.
  - AOD (`subType == 3`): `preview` + `com.hihonor.aod`.
- **Preview requirement for Customize → Icons (`ThemeInfo.getAllInstallIconInfo`, `ThemeInfo.getPreviewImage`):**
  - Icon listing queries DB rows where `spare_two IN (0, 91) OR spare_two IS NULL` and **drops any entry whose cached `preview/` directory has no file matching `preview_icons*`** (`themeInfo.getPreviewImage("icons") == null`).
  - Standalone `subType == 91` cover lookup (`ThemeInfo.getCoverPath`) uses `preview/icon_small.jpg`; full theme (`subType == 0`) cover lookup uses `preview/cover.jpg` (falling back to `preview/preview_unlock_0.jpg`).
  - Built-in system themes (`Crown.hwt`, `Earth.hwt`, `Rebirth.hwt`) include `description.xml`, `icons`, `preview/`, `wallpaper/`, `unlock/`, `com.hihonor.android.launcher`, and other module ZIPs.

## 2. `description.xml` schema & version handling

Verified in `com.hihonor.android.thememanager.common.ThemeInfo` (`parseXml`, `setTransition`, `setTransitionOther`), `j.getThemePackageInfoByPath`, `ItemInfo.equals`, and `ResInitHelper.prepareInfoVersion`:

- **Root tag:** Ignored by `ThemeInfo.parseXml` (`XmlPullParser` inspects direct child tag names only). Both `<HwTheme>` and `<HnTheme>` parse identically; built-in MagicOS 11 themes use `<HnTheme>` with `<version>11.0.11</version>` or `11.0.12` and `<screen>FHD</screen>`.
- **Text length guard:** Any XML text node `> 5,000` characters rejects the entire file (`ThemeInfo.checkTextLength`).
- **Parsed child elements:**
  - Core metadata: `title`, `title-cn`, `version`, `designer`, `designerId`, `author`, `screen` (e.g. `FHD`, `WQHD`), `osversion`, `font`, `font-cn`, `briefInfo`.
  - Subtype / classification: `formatType` (integer: `0` = theme, `3` = AOD, `90` = widget, `91` = icon) and `extra` (JSON object; `extraContentFlag` `"3"` → subType `3`, `"4"` → `90`, `"5"` → `91`, plus localized `zh.title` / `en.title` and `isUsingOriginIcon`).
  - Icon visibility & previews: `icon-show` (`"false"` hides the theme's icons), `icon-title`, `icon-preview`, `themed_icon_enabled` (`"1"` enables themed-icon SVG mode).
  - Other optional tags: `type` (`"font"` sets font resource type), `transition`, `restore`, `wallpaper-dark`, `aod-mode-supported`, `screen-supported-type` (`"external"` filtered on inner screens), `unlock-title`, `unlock-preview`, `supportUserCustomization`.
- **Deduplication identity (`ItemInfo.equals`, `ThemeInfo.equals`):**
  - Local themes (`serviceId <= 0`) are considered identical iff **`subType`, `title`, and `designer` are all equal**.
- **Version comparison on re-scan (`j.checkAllThemes`, `ResInitHelper.prepareInfoVersion`):**
  - Splits `<version>` on `.` and compares up to 3 numeric components (`major.minor.patch`) as integers.
  - When a scanned `.hnt`/`.hwt` matches an existing DB row by `(subType, title, designer)`:
    - If `newVersion > oldVersion` (or the old `packagePath` no longer exists on disk), Themes uninstalls the stale cache and re-extracts the archive.
    - Otherwise, if `checkThemeCacheData(existing)` is true (for non-preset themes, this only checks that the cache folder exists on disk), **Themes skips re-extracting and keeps stale cached previews/metadata**.
  - **Implication for Magic Themer:** Re-exporting a theme with the same `<title>` and `<designer>` should bump `<version>` (e.g., `12.0.1`, `12.0.2`, … or a monotonically increasing 3-part version) so HONOR Themes refreshes its cache when a user updates a previously exported theme.
- **An update must also change the file name (Magic V5, MagicOS 11, 15 December 2026):** importing a higher version also deletes the old version's file. If the new version was written to that same path, Themes deletes the new file and drops the theme. Observed with throwaway themes, scanning through `PageActivity` after each change:

  | Change to a theme Themes already lists | Result after the scan |
  | --- | --- |
  | Higher version, same path | File deleted, theme gone |
  | Old file deleted, higher version recreated at the same path | File deleted, theme gone |
  | Higher version, same path, name with `(1)` | File deleted, theme gone |
  | Higher version at a new path, old file removed | Refreshed |
  | Higher version at a new path, old file left | Refreshed; Themes deletes the old file itself |
  | File renamed, then higher version written to the new name (repeated twice) | Refreshed |
  | Same version, same or new path | Kept |
  | Different title, same path | Old entry replaced by the new one |

  One exception: a real pair on the same phone kept both files, where the older name contained `(1)`.

## 3. Filename sanitization & `.cache` bug in HONOR Themes

Verified in `ThemeInfo.checkThemeFileName`, `ThemeInfo.getCacheInstalledPath`, `ThemeInfo.sdcardCacheInstallPath`, and observed directly in `/sdcard/HONOR/Themes/.cache/` on the Magic V5:

- For `subType == 0` themes, `ThemeInfo.checkThemeFileName()` takes the filename stem before the first `.` and checks every character against the regex `[0-9a-zA-Z_ \\s]`.
- If **any** character falls outside ASCII letters, digits, underscores, or spaces — including `-` (hyphen), `(`, `)`, `'`, `&`, `+`, or extra dots — HONOR Themes **replaces `packageName` in memory with `System.currentTimeMillis() + ".hwt"`**.
- Direct device evidence on Magic V5:
  - `/sdcard/HONOR/Themes/Enix-edited.hnt` and `Enix Whole 2-edited.hnt` produced `.cache/1795779758322.hwt/` and `.cache/1796484128723.hwt/`.
  - `installTheme()` extracts previews/metadata to the app-private cache (`/sdcard/Android/data/com.hihonor.android.thememanager/files/Download/HONOR/Themes/.cache/<packageName>/`) and then mirrors them to `/sdcard/HONOR/Themes/.cache/<packageName>/`.
- **Implication for Magic Themer:** Default suggested filenames should use only `[0-9A-Za-z_ ]` (for example `Enix Whole edited.hnt` instead of `Enix Whole-edited.hnt`, and avoiding parentheses/punctuation) so HONOR Themes never mutates `packageName` to a timestamped `.hwt`.

## 4. Theme discovery & root cause of the force-stop workaround

Verified via exhaustive call-graph audit of `com.hihonor.android.thememanager` (`j.scanAllTheme`, `j.startScanThemeTask`, `j.getScanPath`, `service.ThemeService`, `PageActivity`, `PageModel$onPreload$2`, `LocalMineFragment`, `NewLocalThemeActivity`, `LocalPickIconActivity`, `LocalTypeActivity`, `SettingsPreviewContentProvider`, `BroadcastCenter`):

- **Scanned directories (`j.getScanPath`):**
  1. App-private downloads: `/sdcard/Android/data/com.hihonor.android.thememanager/files/Download/HONOR/Themes` (plus `DiyTheme/` and `payed/`).
  2. Public shared storage (`j.externalThemePath`): `/sdcard/HONOR/Themes` (from `j.getStoragePathPrefix()`, property `mscw.system.folderPrefix` defaulting to `HONOR/Themes`).
  3. System preset theme directories (`j.getDefaultThemePathList()`).
- **No filesystem watcher:** There is **no `FileObserver`**, no `MediaStore` observer, and no scan on `MEDIA_SCANNER_FINISHED` (`BroadcastCenter.simChangedOrMediaScanFinished` does not call `scanAllTheme`).
- **Complete list of `j.startScanThemeTask()` triggers** (which enqueues `ThemeService` `ACTION_SCAN_GET_STORAGE_PERMISSION` → `j.scanAllTheme`):
  1. `PageModel$onPreload$2` — runs during **`PageActivity.onCreate()`** → `PageModel.onModelTask()` → `onInitPreload()`.
  2. `LocalMineFragment$onView$6` — runs 500 ms after **`LocalMineFragment.onView()`** (initial view creation only — **not** `onResume()` and **not** `onMineTabSelected()`).
  3. `LocalTypeActivity` / `LocalPickIconActivity` — runs 500 ms after `onCreate()` (manifest-protected by `hihonor.android.permission.HW_SIGNATURE_OR_SYSTEM`; unreachable by third-party apps directly).
  4. `ThemeManagerApp$onCreate$2$list$4` and `SettingsPreviewContentProvider.call("start_scan_theme")` — **only** if the `.cache` directory does not yet exist.
  5. `FontManagerActivity`, `WallPaperSetActivity`, `WallPaperSetDetailActivity`, `ThemeManagerActivity`, and `theme/e.java` (after uninstalling a theme).
- **Why `NewLocalThemeActivity` ("My downloads") and warm resumes missed new exports:**
  - `NewLocalThemeActivity` never calls `startScanThemeTask()`; it only queries `ThemeManagerProvider` (which is guarded by `com.hihonor.android.thememanager.permission.THEME_PROVIDER_ACCESS`).
  - When HONOR Themes is already alive in a warm task (`HwThemeManagerActivity` on top), calling `PackageManager.getLaunchIntentForPackage("com.hihonor.android.thememanager")` (or tapping the Themes icon) merely resumes `HwThemeManagerActivity`. Neither `PageActivity.onCreate()` nor `LocalMineFragment.onView()` runs, so **`startScanThemeTask()` never executes**.
  - Force-stopping killed the warm task/process so the next launch ran `PageActivity.onCreate()` and `LocalMineFragment.onView()`, triggering `startScanThemeTask()`.
- **Eliminating the force-stop workaround (verified 10/10 on Magic V5):**
  - `com.hihonor.android.thememanager.PageActivity` is `android:exported="true"` with **no permission requirement** (`launchMode="singleTop"`).
  - Launching `PageActivity` explicitly with `Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK` clears the warm `HwThemeManagerActivity` task stack and creates a fresh `PageActivity` (and then a fresh `HwThemeManagerActivity` + `LocalMineFragment`), invoking `j.startScanThemeTask()` **without force-stopping or killing the Themes process**. Verified 10/10 consecutive trials in `qa/discovery_test.py` (`2.52s–6.67s` while HONOR Themes stayed on warm PID `4280`).
  - Note: Magic Themer v0.6's SAF rename staging remains useful to prevent reading a half-written file, even though no `FileObserver` exists.

## 5. Framework icon registration, lookup order, exclusions & aliases

Verified in `framework-magic.jar` (`HwThemeManagerImpl.updateIconCache`, `HwResourcesImpl.loadHnDrawable`, `HwResourcesImpl.getThemeIcon`, `HwResourcesImpl.addIconBackgroundInner`, `ZipResourcesAdapter`, `CubeResourcesAdapter`, `IconBitmapUtils`, `ZipFileCache`), `framework.jar` (`AbsResources`), and `HnLauncher6.apk` (`IconCache`, `LauncherIconManager`, `NewThemeUpdateContentObserver`):

- **Icon cache registration (`HwThemeManagerImpl.updateIconCache`):**
  - Registers each launcher icon under key `iconResId + "#" + installedPackageName` with `CacheEntry(name = activityName ?: packageName, type = if (activityDeclaresOwnIcon) 1 else 0)`.
  - **Hard-coded substring exclusions (never registered in `IconCache`, so never themed or masked):**
    - Any launcher activity (or package name when no activity name is supplied) whose lowercased string contains `"shortcut"` or `".cts"`, except explicit allowlist checks: substring `"vassistant"`, exact equals `com.google.android.apps.wearables.maestro.companion.ui.shortcutactivity`, or exact equals `com.ctsi.cloudmeeting.mobile.ui.splashactivity`.
- **Lookup guard (`HwResourcesImpl.loadHnDrawable` → `getThemeIcon`):**
  - Computes key `iconResId + "#" + getThemePackageName(iconResId, null)` (the package name in `resources.arsc`). If it does not match the registered `iconResId + "#" + installedPackageName`, lookup aborts immediately — confirming why repackaged builds with mismatched `resources.arsc` packages (such as DroidDeck's Antutu variant) receive neither a themed icon nor a fallback mask.
  - Additional framework skips: `checkWhiteListApp` (`sDisThemeIcons` from `hw_launcher_load_icon.xml`, active only for official HONOR themes), `checkWhiteImgFile` (`sDisThemeActivityIcons`), and `isSkipMarketThemeIcon` (`Settings.Secure.iconUpdate == 1`).
- **Exact icon lookup order inside `/data/themes/<userId>/icons` (`HwResourcesImpl.getThemeIcon`):**
  1. Adaptive icon directory by activity class: `<activityClassName>/foreground.png` + `<activityClassName>/background.png`
  2. Adaptive icon directory by package name: `<packageName>/foreground.png` + `<packageName>/background.png`
  3. Flat activity PNG (only when `CacheEntry.type == 1`, i.e., launcher activity declares its own `android:icon`): `<activityClassName>.png`
  4. Package alias flat PNG (`getNewPackage(packageName)` via `AbsResources.getTypeMap("app_package")`): `<aliasedPackage>.png`
  5. Flat package PNG: `<packageName>.png`
- **Package alias table (`AbsResources`):**
  - `AbsResources` loads `app_package` from `/system/magic/china/xml/HnResourceMap.json` or `/product_h/region_comm/china/xml/HnResourceMap.json`.
  - **On EEA / global MagicOS 11 (`MBH-N49`), neither file exists**, so `app_package` alias remapping is `null` at runtime; HONOR system apps must be named by their actual installed package/activity names (e.g., `com.hihonor.calendar`, `com.hihonor.deskclock`, `com.hihonor.contacts`, `com.hihonor.mms`, `com.hihonor.camera`, `com.hihonor.photos`).
  - `/system/magic/oversea/xml/hn_launcher_componentchange_config.xml` remaps `com.hihonor.himovie` → `com.hihonor.himovie.overseas`.

## 6. Fallback masks, borders, backgrounds & dark mode

Verified in `HwResourcesImpl.addIconBackgroundInner`, `HwResourcesImpl.getAllBgImage`, `ZipResourcesAdapter`, and `IconBitmapUtils.composeIcon`:

- **Legacy single-layer fallback (used by third-party icon themes):**
  - `icon_mask.png`: alpha-multiplies the source icon (`(srcA * maskA) / 255`); opaque pixels keep, transparent pixels clip (inverse of ADW/Nova `DST_OUT` `<iconmask>`).
  - `icon_border.png`: drawn on top of the composited icon, **and `sBmpBorder != null` is checked as a prerequisite before `getAllBgImage()` loads any `icon_background*.png`** (`HwResourcesImpl.getAllBgImage`). Omitting `icon_border.png` silently disables `icon_background_0.png`..`N`.
  - `icon_background_0.png`, `icon_background_1.png`, …: drawn behind the masked icon (randomly/deterministically selected per app).
- **Modern multi-round-level directories (used by built-in MagicOS 11 themes):**
  - `icon_masks/{default,round_2,round_3,round_4}.png` + `icon_masks/icons_config.xml`, `icons_backgrounds/` (with `fg_mask.png`), `icon_borders/`, `icon_folders/`, `icon_paths/*.svg`, `folder_paths/*.svg`, `transparent_config.xml`.
  - When present as ZIP directories (`ZipFileCache.isDir()`), `ZipResourcesAdapter` selects the asset matching the user's chosen icon corner roundness level.
- **Themed icons toggle (`ThemedIconUtils`, `CubeResourcesAdapter`):**
  - Controlled by `Settings.Global.themed_icon_enabled == "1"`. When enabled, HONOR Launcher tints monochrome adaptive layers or Cube SVGs; normal icon packs operate with `themed_icon_enabled` off (`"0"` / `"2"`).

### Icon shape: flat PNGs, `icon_mask.png` and `icon_masks/`

Tested on 29 December 2026 on a Magic V5 (`MBH-N49`, `11.0.0.136(C430E5R2P1)`) with two crafted themes whose icons were plain squares, circles, squircles, teardrops and rounded squares. "Live" results were seen on the cover display. Themes made with Magic Themer's own code were then applied on the unfolded inner display, and on the cover display on 30 December.

| Theme contents | Flat `<package>.png` icons | Apps the theme doesn't cover, and `<package>/foreground+background` icons |
| --- | --- | --- |
| `icon_mask.png` + `icon_border.png`, **no `icon_masks/`** (live) | Drawn exactly as supplied. A full square stays a full square; nothing is clipped | Clipped by `icon_mask.png` |
| **With `icon_masks/`** (live) | **Also clipped** by the current level. A teardrop baked into the PNG lost its point | Clipped by the current level |

- **No `icon_mask.png` at all (live, inner display):** apps the theme doesn't cover lose HONOR's usual rounding. Adaptive icons such as Play Store, Gmail and WhatsApp were drawn as sharp-cornered squares. Choosing a shape in Magic Themer always writes a mask.
- `HwResourcesImpl.getThemeIcon` sends flat icons through `handleRoundCornerAndBg` → `addIconBackgroundInner` → `IconBitmapUtils.composeIcon` (DST_IN) only when `ZipResourcesAdapter.isSupportMultiMask()` finds the folder. So a shape belongs either in the PNGs (no `icon_masks/`) or in the masks (with square, edge-to-edge PNGs), never in both.
- **Icon rounding slider (live):** HONOR Themes → Me → Customise → Icons → **Icon rounding** is disabled for themes without `icon_masks/` and enabled with it. Its four stops, from square to circle, use `round_2`, `default`, `round_3` and `round_4`; `default` was the initial position. `CubeResourcesAdapter.getRoundLevel()` reads the stop from `cube_round_level_overlay` and falls back to `icon_mask.png`; the launcher's `IconPathUtils.initThemePkgLevel` needs every level named in `icons_config.xml` to exist.
- **Magic Themer:** a chosen shape is baked into every PNG and into `icon_mask.png`, with an invisible `icon_border.png` and no `icon_masks/`. **Adjustable in HONOR Themes** (rounded square only) writes square PNGs plus the four levels instead. On the inner display, a 7,959-icon teardrop theme showed one clean outline on the home screen, dock and in folders. The adjustable version showed the chosen roundness, and HONOR's slider previewed all four stops (previewed, not applied). Those two files came from a development build that still drew some artwork at the tile's edge out into streaks. Themes saved after that fix were clean on the cover display, where the slider was enabled and started at the chosen roundness.

### Dark mode and theme icons

**A local icon theme can't have separate light and dark icons on this build.** Tested live on the same phone by switching dark mode with a crafted theme applied through **Customise → Icons**:

| Tried in the theme | Result |
| --- | --- |
| `<package>_dark.png`, `<package>_night.png`, and copies under `night/`, `dark/` and `drawable-night/` | Ignored |
| `<package>/foreground_dark.png`, `background_dark.png`, `monochrome.png` | Ignored; the adaptive pair without a suffix was used in both modes |
| `<themed_icon_enabled>1</themed_icon_enabled>` in `description.xml` | Ignored; `Settings.Global.themed_icon_enabled` stayed `0` |

- **What dark mode does change (live):** the same artwork is multiplied by `#F5F5F5`. White became 245 and red `(193, 65, 58)` became `(186, 62, 56)`, matching `COLOR_FOR_DARKER_ICON = -657931` in `getDarkerBitmap`.
- **Why:** `HwResourcesImpl.getThemeIcon` builds its paths from the activity and package name only; no night qualifier reaches the `icons` archive. The night-aware lookups (`getThemeDrawable`, `loadThemedrawable(isNight)`, `loadThemeColor`) belong to per-package module ZIPs. Applying only icons (`m74.applyIcon`, `DiyApplySource`) doesn't install those and always calls `enableThemedIcon(false)`; only a complete theme apply (`ApplyManager.additionalWork`) honours the flag. This module route is **code evidence only**: a complete apply would have replaced the owner's wallpaper and lock screen, so it wasn't run.
- **HONOR's own "Colour" icon mode** replaces theme art rather than recolouring it. In the editor preview (not applied) themed Gallery and Calculator icons gave way to HONOR's own vectors. `getCubedAppIcon` uses the app's own monochrome vector, then the `CubeRes.hnp` plugin (110 allowed packages), then the original in a circle. A theme can't add to that list.
- **HONOR's system apps have nothing to recolour:** all 24 launchable `com.hihonor.*` apps under 120 MB, checked with `aapt2`, ship one flat PNG or WebP with no adaptive or monochrome layer. Magic Home, Health and Photos were larger and weren't checked.
- **Magic Themer:** **HONOR system apps → Light / Dark** redraws the phone's own system icons as a matching set, on the phone, when the theme is saved. No HONOR artwork ships with the app. The result is fixed, and each version has its own theme name because HONOR Themes keeps one theme per name and designer. Switching between them means applying the other theme. Light and Dark sets built on a PC with the app's own code, from 24 system icons pulled from the V5, displayed correctly on both displays.

## 7. Dynamic icons (calendar & clock)

Verified in `HnLauncher6.apk` (`CalenderDynamicUpdater`, `ClockDynamicUpdater`, `DynamicIconDrawer`) and `HwResourcesImpl.getDrawableForDynamic`:

- All dynamic PNGs are read from `/data/themes/<userId>/icons` at path `dynamic_icons/<packageName>/<iconName>.png`.
- **Live Calendar (`CalenderDynamicUpdater`, `DynamicIconDrawer`):**
  - Applies to `com.android.calendar` and `com.hihonor.calendar` (`AllInOneActivity`).
  - Lookup priority for the background artwork:
    1. `dynamic_icons/com.android.calendar/ic_calendar_background.png` — preferred **adaptive** path (`mIsAdaptive = true`, passes through `IconBitmapUtils.getDynamicThemedIcon`, preserves adaptive icon masking/roundness on MagicOS 11).
    2. `dynamic_icons/com.android.calendar/calendar_background.png` — legacy non-adaptive fallback (`mIsAdaptive = false`).
    3. Per-day sprite fallback (`DynamicIconDrawer.createBitmap`): `calendar<1..31>.png` + `day<1..7>_{ch,en}.png`.
    4. Static icon from `IconCache` if none of the above exist.
  - Text colors are loaded from `com.hihonor.android.launcher` (`theme.xml` inside the `com.hihonor.android.launcher` module ZIP):
    - `calendar_dynamic_date` (day-of-month numeral, `HONOR Sans VF` weight 600)
    - `calendar_dynamic` (weekday label, `sans-serif` weight 600)
    - `calendar_dynamic_shadow` (text drop shadow)
  - **Magic Themer v0.8.0 strategy:** Prefer path #3 — omit `ic_calendar_background.png` and `calendar_background.png` and export the icon pack's exact 31 day-of-month drawables as `dynamic_icons/com.android.calendar/calendar1.png` … `calendar31.png` (without `day<1..7>_{ch,en}.png`, which `DynamicIconDrawer.drawLayer` skips cleanly when absent). `CalenderDynamicUpdater` then displays the pack's authentic artwork and typography for today's day of the month with zero synthetic text collision, zero ghosting, and full support for frameless line-art packs such as Arcticons. Packs with fewer than 31 valid day drawables fall back to reconstructed `ic_calendar_background.png` + `calendar_background.png`.
- **Live Clock (`ClockDynamicUpdater`):**
  - Applies to `com.hihonor.deskclock` and `com.android.deskclock` (`AlarmsMainActivity`).
  - Analog dial mode (`mIsDialStyle = true`, requires at least `dial`, `hour`, and `minute`):
    - `dynamic_icons/com.hihonor.deskclock/ic_deskclock_background.png` (optional; enables `mIsAdaptive = true`)
    - `dynamic_icons/com.hihonor.deskclock/ic_deskclock_dial.png`
    - `dynamic_icons/com.hihonor.deskclock/ic_deskclock_hour.png`
    - `dynamic_icons/com.hihonor.deskclock/ic_deskclock_minute.png`
    - `dynamic_icons/com.hihonor.deskclock/ic_deskclock_second.png` (optional second hand)
  - Digital fallback mode: `dynamic_icons/com.android.deskclock/deskclock_bg.png` (draws time in `R.color.clock_dynamic_icon_color`).
  - Static fallback: if neither dial assets nor `deskclock_bg.png` exist, falls back to the static icon in `IconCache`.

## 8. On-device logging behavior (`logcat` & xlog)

Observed directly on `MBH-N49` (`11.0.0.136(C430E5R2P1)`):
- Retail MagicOS 11 ships with `persist.log.tag=S` (AP logging off); `adb logcat` buffers (`main`, `system`, `crash`, `kernel`) report `0 B readable` and emit only an `(HKS)...(HKE)` header until AP logging is explicitly enabled by the user in HONOR's engineering menu.
- HONOR Themes routes its internal logger (`defpackage.z52` / `HwLog`) through Tencent Mars xlog (`com.tencent.mars.xlog.Log`) into `/sdcard/Android/data/com.hihonor.android.thememanager/files/Log/*.xlog` using ECDH-encrypted blocks (magic `0x07`).
- Because of this, automated on-device verification of discovery and application relies on observable system state:
  - Cache extraction in `/sdcard/Android/data/com.hihonor.android.thememanager/files/Download/HONOR/Themes/.cache/<name>/` and `/sdcard/HONOR/Themes/.cache/<name>/`
  - UI hierarchy verification (`uiautomator dump`) in HONOR Themes → My downloads
  - Active theme state in `/data/themes/0/` (`description.xml`, `icons` size/mtime, `com.hihonor.android.launcher`)
  - Pixel/perceptual icon matching against exported PNGs on cover and unfolded display screenshots.

