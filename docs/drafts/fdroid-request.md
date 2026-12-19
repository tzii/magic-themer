# F-Droid Submission Kit — Magic Themer (`com.tzii.magicthemer`)

This file contains everything needed to submit **Magic Themer** to F-Droid:
- **Option 1 (Recommended):** Open a Merge Request on [`fdroid/fdroiddata`](https://gitlab.com/fdroid/fdroiddata) adding `metadata/com.tzii.magicthemer.yml`.
- **Option 2 (Alternative):** Open a Request for Packaging (RFP) issue on [`fdroid/rfp`](https://gitlab.com/fdroid/rfp).

> **When to submit:** You can submit **`v0.8.1` (`versionCode: 10`) right now** because `v0.8.1` is already published on `main` with a signed release APK (`Magic-Themer-0.8.1.apk`) and green CI. Once `v0.9.0` is merged to `main` and tagged, F-Droid's auto-updater will track it automatically via `UpdateCheckMode: Tags ^v[0-9]+\.[0-9]+\.[0-9]+$` (ignoring pre-release tags like `v0.9.0-rc.1`). Alternatively, wait until `v0.9.0` ships and swap the three `0.8.1` / `10` values noted below.

---

## Option 1 (Recommended): Merge Request to `fdroid/fdroiddata`

### Metadata file path
`metadata/com.tzii.magicthemer.yml`

### File contents (`metadata/com.tzii.magicthemer.yml`)

```yaml
Categories:
  - Theming
License: GPL-3.0-only
AuthorName: tzii
AuthorWebSite: https://tzii.github.io/
WebSite: https://tzii.github.io/magic-themer/
SourceCode: https://github.com/tzii/magic-themer
IssueTracker: https://github.com/tzii/magic-themer/issues
Changelog: https://github.com/tzii/magic-themer/blob/HEAD/CHANGELOG.md

AutoName: Magic Themer

RepoType: git
Repo: https://github.com/tzii/magic-themer.git
Binaries: https://github.com/tzii/magic-themer/releases/download/v%v/Magic-Themer-%v.apk

Builds:
  # When submitting after v0.9.0 is released, update versionName, versionCode, commit,
  # CurrentVersion, and CurrentVersionCode to 0.9.0 / <versionCode> / v0.9.0.
  - versionName: 0.8.1
    versionCode: 10
    commit: v0.8.1
    subdir: app
    gradle:
      - yes

AllowedAPKSigningKeys: 8f4e78877186c72e128376d60e231aa108ba8009ad59a44b534fc29216b9e460

AutoUpdateMode: Version
UpdateCheckMode: Tags ^v[0-9]+\.[0-9]+\.[0-9]+$
CurrentVersion: 0.8.1
CurrentVersionCode: 10
```

> **Note on `UpdateCheckMode`:** The space (not colon) between `Tags` and `^v[0-9]+\.[0-9]+\.[0-9]+$` matches `fdroidserver/checkupdates.py` (`mode[5:]`), ensuring pre-release tags such as `v0.9.0-rc.1` and `v0.6.0-debug` are ignored.

### Commands (fork `fdroid/fdroiddata` on GitLab first)

```bash
git clone https://gitlab.com/<your-gitlab-user>/fdroiddata.git
cd fdroiddata
git checkout -b add-com.tzii.magicthemer

# Place the YAML above at metadata/com.tzii.magicthemer.yml
# Validate metadata and verify reproducible build (requires fdroidserver + Android SDK):
fdroid readmeta
fdroid lint com.tzii.magicthemer
fdroid build --verify --verbose --latest com.tzii.magicthemer

git add metadata/com.tzii.magicthemer.yml
git commit -m "New App: com.tzii.magicthemer"
git push -u origin add-com.tzii.magicthemer
```

### Merge Request title
```text
Add Magic Themer (com.tzii.magicthemer)
```

### Merge Request description (copy-paste)

```markdown
### Introduction
**Magic Themer** (`com.tzii.magicthemer`) is a free, GPL-3.0-only, completely offline Android app that converts installed Android icon packs (Nova, ADW, Lawnchair, Smart Launcher, etc.) into native HONOR / MagicOS `.hnt` icon themes. It also lets users edit existing local `.hnt` themes non-destructively and fill missing icons with ranked offline suggestions.

- **Zero network access / zero telemetry:** no `INTERNET` permission (only `com.tzii.magicthemer.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` from AndroidX/Material).
- **Reproducible builds enabled:** `vcsInfo { include = false }` and `dependenciesInfo { includeInApk = false; includeInBundle = false }` are configured in `app/build.gradle.kts`.
- **Fastlane metadata included:** English (`en-US`) and Italian (`it-IT`) descriptions, screenshots, icon, and changelogs live in `fastlane/metadata/android/`.
- **AI-assisted development disclosure:** Parts of this app's implementation and review were assisted by AI coding tools. I am the author and maintainer (`tzii`), have reviewed and tested the app on real hardware (HONOR Magic V5, MagicOS 10 & 11) plus unit/QA test harnesses, and take full accountability for code quality, security, licensing, and ongoing maintenance.

### Checklist
- [x] The app complies with the [inclusion criteria](https://f-droid.org/docs/Inclusion_Policy/).
- [x] I am the upstream app author (`tzii`).
- [x] The app is not already listed in `fdroiddata` or `fdroid/rfp`.
- [x] Fastlane metadata (`en-US` and `it-IT`, screenshots, changelogs ≤ 500 chars) is present in the upstream repo.
- [x] Zero proprietary dependencies, zero tracking, zero ads, zero `INTERNET` permission.
- [x] Reproducible build configured (`Binaries` and `AllowedAPKSigningKeys` provided).

### Build details
- Gradle wrapper: `9.9.2` (SHA-256 verified via `distributionSha256Sum`)
- AGP: `9.5.3` / Kotlin: `2.4.21` / `compileSdk`: `37` / `targetSdk`: `37` / `minSdk`: `26`
- Minimum JDK for Gradle 9 / AGP 9: **JDK 17** (CI runs on Temurin JDK 21)
- Signing certificate SHA-256: `8f4e78877186c72e128376d60e231aa108ba8009ad59a44b534fc29216b9e460`
- Pre-release tags excluded via `UpdateCheckMode: Tags ^v[0-9]+\.[0-9]+\.[0-9]+$`

### Links
- Source code: https://github.com/tzii/magic-themer
- Website: https://tzii.github.io/magic-themer/
- Issue tracker: https://github.com/tzii/magic-themer/issues
- Reproducible build notes: https://github.com/tzii/magic-themer/blob/main/docs/FDROID.md
- Releases: https://github.com/tzii/magic-themer/releases
```

### Troubleshooting cross-OS reproducibility (`diffoscope`)
The local release APKs on Windows were built with **Android Studio JBR (JDK 25)**, while F-Droid's Debian buildserver typically uses **Linux OpenJDK 17 or 21**. If GitLab CI's `fdroid build --verify` reports a `diffoscope` mismatch against `Binaries:`:
1. **Best fix (keep reproducible builds):** build and sign the official release APK on Linux with JDK 21 (e.g. WSL/Docker) using the same keystore and upload it to the GitHub Release, or pin the exact JDK version in `sudo:` inside the `Builds:` entry if needed.
2. **Fallback (initial MR):** remove `Binaries:` and `AllowedAPKSigningKeys:` from `metadata/com.tzii.magicthemer.yml` so F-Droid builds from source and signs with its repository key, then re-enable reproducible builds in a follow-up MR once the build environments match.

---

## Option 2 (Alternative): Request for Packaging (`fdroid/rfp`)

If you prefer to start with an automated review issue instead of a direct merge request, open a new issue on <https://gitlab.com/fdroid/rfp/-/issues> using this body:

```markdown
* [x] The app complies with the [inclusion criteria](https://f-droid.org/docs/Inclusion_Policy/?title=Inclusion_Policy).
* [x] The app is not already listed in the repo or issue tracker.
* [x] The app has not already been requested.
* [x] The upstream app source code repo contains the app metadata _(summary/description/images/changelog/etc)_ in a Fastlane folder structure (`fastlane/metadata/android/`).
* [x] I am the original app author and support inclusion.

Note: Parts of the codebase were developed with AI coding assistance under full human maintainer review, testing on real hardware, and ongoing ownership. The app has zero `INTERNET` permission, zero ads/tracking, and builds reproducibly.

#### APPLICATION ID: com.tzii.magicthemer

```yaml
Categories:
  - Theming
License: GPL-3.0-only
AuthorName: tzii
AuthorWebSite: https://tzii.github.io/
WebSite: https://tzii.github.io/magic-themer/
SourceCode: https://github.com/tzii/magic-themer
IssueTracker: https://github.com/tzii/magic-themer/issues
Changelog: https://github.com/tzii/magic-themer/blob/HEAD/CHANGELOG.md
AutoName: Magic Themer
RepoType: git
Repo: https://github.com/tzii/magic-themer.git
```

*(Summary, descriptions, screenshots, icon, and changelogs are provided in `fastlane/metadata/android/en-US/` and `it-IT/`. A full reproducible-build metadata recipe is documented at `docs/FDROID.md`.)*
```
