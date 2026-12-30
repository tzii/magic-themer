# F-Droid & Obtainium Distribution Guide (Reproducible Build)

Magic Themer targets the official **[F-Droid](https://f-droid.org/)** repository with a reproducible build, so F-Droid ships the APK signed with the project's own key. **[Obtainium](https://github.com/ImranR98/Obtainium)** installs the same APK from GitHub Releases, and users can switch between the two.

- **Recipe:** [`docs/drafts/com.tzii.magicthemer.yml`](drafts/com.tzii.magicthemer.yml) (for `v0.9.1`, code `13`)
- **Submission steps and merge request text:** [`docs/drafts/fdroid-request.md`](drafts/fdroid-request.md)

> Why not IzzyOnDroid? It does not accept AI-assisted code. F-Droid's inclusion policy had no rule on AI-assisted development when checked on 2026-12-26, so the merge request simply discloses it.

## Reproducible build settings (`app/build.gradle.kts`)

- `dependenciesInfo { includeInApk = false; includeInBundle = false }` strips Google's encrypted dependency block from the signing block.
- `buildTypes.release { vcsInfo { include = false } }` strips `META-INF/version-control-info.textproto`.
- No timestamps, random UUIDs or host paths are embedded in `BuildConfig` or resources.

## Reproducibility results

### Windows JDK 25 and Linux JDK 21 match (v0.9.0, checked 2026-12-26)

The published `Magic-Themer-0.9.0.apk` was built on Windows with Android Studio's JBR (JDK 25). A build of the same commit (`6fcfc63`) on Linux with OpenJDK 21 is identical in every byte except the APK signature:

| Part | Result |
| --- | --- |
| ZIP entries: DEX, `resources.arsc`, manifest, `META-INF/`, order, compression, timestamps | identical (2,065,572 bytes, 717 entries) |
| ZIP central directory | identical (49,640 bytes) |
| APK Signing Block | only in the published APK (4,096 bytes) |

`fdroid build` (fdroidserver 2.4.6) with the `Binaries:` recipe copied the published signature onto its own build and reported `compared built binary to supplied reference binary successfully`.

So releases can keep being signed on Windows, and `Binaries:` stays in the recipe.

Limits: the Linux machine was arm64 and ran AGP's x86-64 `aapt2` 9.5.3 through QEMU, while F-Droid builds on x86-64 Debian with OpenJDK 21. F-Droid's CI run on the merge request is the final check.

### Unsigned release hashes

| Version | Commit | Unsigned size | Unsigned SHA-256 |
| --- | --- | --- | --- |
| 0.9.0 (12) | `6fcfc63` | 2,115,234 | `8bffda01f4238af07b14bbfdfce97ea534df08789794aad96c4ec964297d54d1` |
| 0.9.1 (13) | `4646154` (same app source as the tag, `514f125`) | 2,101,122 | `1236b73feb1586bb7c80fb6aa89f37f1ec48da533c1ee49cbf36166cede8bb9a` |

The published, signed `v0.9.0` APK has SHA-256 `ff6f40952aab5dc240da0317fc7b812723cef284cab9a5cf1d93b5270e9c293c`. The published, signed `v0.9.1` APK has SHA-256 `bda8bc38898def6f20bd20d49eba50547767084eb72cc9e63cb8a4e37245544c`.

### Check a signed APK before publishing it

Build it without caches:

```bash
./gradlew --no-build-cache --no-configuration-cache --rerun-tasks :app:clean :app:assembleRelease
```

Then print the hash it would have without its signature:

```bash
python qa/unsigned_sha256.py app/build/outputs/apk/release/app-release.apk
```

For `v0.9.1` this must print `1236b73f…`, unless something that goes into the APK changed after `4646154`. In that case, compare it with an unsigned Linux build of the new commit. On an arm64 Linux machine, the `aapt2` override must be the version that matches AGP.

## F-Droid build environment

| Need | Status |
| --- | --- |
| JDK | F-Droid's CI selects OpenJDK 21; the build needs 17 or newer |
| Gradle 9.9.3 | listed in F-Droid's Gradle checksum log with the same SHA-256 as our wrapper |
| Android SDK Platform 37 | AGP downloads it; its licence hash (`24333f8a…`) is already accepted on the buildserver |
| `sudo:`, `srclibs:`, `prebuild:`, `scanignore:` | none needed |

If the merge request's build job says Platform 37 is missing, add this to the build entry; merged recipes already use it:

```yaml
    prebuild: sdkmanager "platforms;android-37.0"
```

If `Binaries:` ever stops matching because of the JDK, build and sign the release on Linux with JDK 21, or install `openjdk-25-jdk-headless` through `sudo:` as other recipes do. Do not drop `Binaries:` to get accepted sooner: F-Droid would sign with its own key, and its merge request template says reproducible builds can't be enabled afterwards.

## Permissions

`aapt2 dump permissions` lists only AndroidX's private `com.tzii.magicthemer.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`. There is no `INTERNET` permission.

## Later releases

Once the app is accepted, F-Droid's bot picks up each `vX.Y.Z` tag by itself; `-rc` and `-debug` tags are ignored. For every release:

1. Add `fastlane/metadata/android/{en-US,it-IT}/changelogs/<versionCode>.txt` (500 characters at most) before tagging.
2. Upload the signed APK as `Magic-Themer-X.Y.Z.apk` as soon as the tag is pushed, because the recipe downloads that exact name.
