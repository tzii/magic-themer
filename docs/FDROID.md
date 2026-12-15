# F-Droid & Obtainium Distribution Guide (Reproducible Build)

Magic Themer is prepared for **[F-Droid](https://f-droid.org/)** (official repository, reproducible build) and **[Obtainium](https://github.com/ImranR98/Obtainium)** (one-tap GitHub Releases install and auto-updates), with Fastlane metadata in `fastlane/metadata/android/`.

> Why F-Droid + Obtainium instead of IzzyOnDroid? IzzyOnDroid enforces a blanket ban on AI-assisted code; F-Droid evaluates submissions on FOSS licensing, reproducible builds, absence of proprietary dependencies, and human maintainer accountability.

## App & Repository Metadata

- **Application ID:** `com.tzii.magicthemer`
- **Source repository:** `https://github.com/tzii/magic-themer`
- **License:** `GPL-3.0-only`
- **Fastlane metadata:** `fastlane/metadata/android/en-US/` and `fastlane/metadata/android/it-IT/`
- **Categories:** `Theming`
- **Anti-features:** None (zero `INTERNET` permission, zero tracking, zero proprietary blobs, zero ads)
- **Signing certificate SHA-256:** `8f4e78877186c72e128376d60e231aa108ba8009ad59a44b534fc29216b9e460`

## Reproducible Build Settings (`app/build.gradle.kts`)

- `dependenciesInfo { includeInApk = false; includeInBundle = false }` — strips Google's encrypted dependency signing block.
- `buildTypes.release { vcsInfo { include = false } }` — strips `META-INF/version-control-info.textproto` so builds remain deterministic across checkouts.
- No build timestamps, random UUIDs, or host paths are embedded in `BuildConfig` or resources.

## Local Reproducibility Verification (v0.8.1 / code 10)

Two consecutive clean release builds (`./gradlew :app:clean :app:assembleRelease`) with JDK 25 / Gradle 9.9.2 / AGP 9.5.3 produced byte-for-byte identical signed APKs:

```text
REPRO_BUILD_1: app-release.apk (1994410 bytes) SHA256=89382B44C3276414C1767F7B10428539007819EB092D3AC3505D3A1C8735BCB4
REPRO_BUILD_2: app-release.apk (1994410 bytes) SHA256=89382B44C3276414C1767F7B10428539007819EB092D3AC3505D3A1C8735BCB4
REPRO_MATCH:   True
```

Permissions verified via `aapt2 dump permissions`:
```text
package: com.tzii.magicthemer
permission: com.tzii.magicthemer.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION
uses-permission: name='com.tzii.magicthemer.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'
```

## Ready-to-Submit F-Droid Recipe (`metadata/com.tzii.magicthemer.yml`)

```yaml
Categories:
  - Theming
License: GPL-3.0-only
AuthorName: tzii
WebSite: https://tzii.github.io/magic-themer/
SourceCode: https://github.com/tzii/magic-themer
IssueTracker: https://github.com/tzii/magic-themer/issues
Changelog: https://github.com/tzii/magic-themer/blob/HEAD/CHANGELOG.md

AutoName: Magic Themer

RepoType: git
Repo: https://github.com/tzii/magic-themer.git
Binaries: https://github.com/tzii/magic-themer/releases/download/v%v/Magic-Themer-%v.apk

Builds:
  - versionName: 0.8.1
    versionCode: 10
    commit: v0.8.1
    subdir: app
    gradle:
      - yes

AllowedAPKSigningKeys: 8f4e78877186c72e128376d60e231aa108ba8009ad59a44b534fc29216b9e460

AutoUpdateMode: Version
UpdateCheckMode: Tags
CurrentVersion: 0.8.1
CurrentVersionCode: 10
```

## Submission Steps (Owner Action)

1. Push the release commit, verify GitHub Actions CI is green, tag `v0.8.1`, and attach the signed `Magic-Themer-0.8.1.apk` + `.sha256` to the GitHub Release (matching the `Binaries:` URL pattern above).
2. Open a merge request against `https://gitlab.com/fdroid/fdroiddata` adding `metadata/com.tzii.magicthemer.yml` (disclosing AI-assisted development transparently alongside full maintainer ownership and passing `fdroid build --verify`).
3. Users can already install and auto-update directly via **Obtainium** using the **Get it on Obtainium** badge in `README.md`.
