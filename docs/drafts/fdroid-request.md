# F-Droid submission kit: Magic Themer v0.9.1

Open a merge request on [`fdroid/fdroiddata`](https://gitlab.com/fdroid/fdroiddata) that adds one file, `metadata/com.tzii.magicthemer.yml`. An RFP issue is not needed when you submit the recipe yourself.

## Before you start

- [ ] `v0.9.1` is tagged on `main` and pushed.
- [ ] `Magic-Themer-0.9.1.apk`, signed with the permanent key, is attached to the [v0.9.1 release](https://github.com/tzii/magic-themer/releases/tag/v0.9.1). F-Droid's build fails without it.
- [ ] `python qa/unsigned_sha256.py Magic-Themer-0.9.1.apk` matches the Linux hash in [`docs/FDROID.md`](../FDROID.md#unsigned-release-hashes).

## 1. Create the branch

Run this in Git Bash, Linux or macOS, from the folder that contains your `magic-themer` checkout:

```bash
git -C magic-themer fetch origin --tags
COMMIT=$(git -C magic-themer rev-parse 'v0.9.1^{commit}')   # the commit, not the tag object
echo "$COMMIT"

git clone --filter=blob:none https://gitlab.com/tizzone/fdroiddata.git
cd fdroiddata
git remote add upstream https://gitlab.com/fdroid/fdroiddata.git
git fetch upstream master
git switch -c com.tzii.magicthemer --no-track upstream/master

git -C ../magic-themer show origin/main:docs/drafts/com.tzii.magicthemer.yml \
  | sed "s/REPLACE_WITH_V0_9_1_COMMIT/$COMMIT/" > metadata/com.tzii.magicthemer.yml
grep commit: metadata/com.tzii.magicthemer.yml              # must show the 40-character hash

git add metadata/com.tzii.magicthemer.yml
git commit -m "New app: Magic Themer"
git push -u origin com.tzii.magicthemer
```

If `fdroiddata` is already cloned, skip the clone and start from the `git fetch` line. The recipe is read from `origin/main`, so this kit must be merged first.

Optional local checks, on Linux with `pip install fdroidserver`:

```bash
fdroid lint com.tzii.magicthemer
fdroid rewritemeta com.tzii.magicthemer && git diff --exit-code
fdroid checkupdates --allow-dirty com.tzii.magicthemer
fdroid build -v -l com.tzii.magicthemer                     # also compares with Binaries:
```

## 2. Open the merge request

<https://gitlab.com/tizzone/fdroiddata/-/merge_requests/new?merge_request%5Bsource_branch%5D=com.tzii.magicthemer>

Target `fdroid/fdroiddata`, branch `master`. Title:

```text
New app: Magic Themer
```

Read the description below before posting it. It speaks for you, so correct anything that isn't true, especially the AI and testing lines.

```markdown
## Abstract for new app inclusion

### Please introduce the functions and usage of your app in summary, and also attach some screenshots.

Magic Themer turns Android icon packs already installed on the phone into icon themes for HONOR / MagicOS (`.hnt`), whose Themes app can't use icon packs directly. You choose a pack, fill in missing icons app by app, save the theme, and apply it in HONOR Themes. It can also edit existing local `.hnt` files.

It works offline: there is no `INTERNET` permission, and no ads, accounts or analytics.

| | | |
|---|---|---|
| ![](https://raw.githubusercontent.com/tzii/magic-themer/v0.9.1/fastlane/metadata/android/en-US/images/phoneScreenshots/1_home_after.png) | ![](https://raw.githubusercontent.com/tzii/magic-themer/v0.9.1/fastlane/metadata/android/en-US/images/phoneScreenshots/2_apps_original.png) | ![](https://raw.githubusercontent.com/tzii/magic-themer/v0.9.1/fastlane/metadata/android/en-US/images/phoneScreenshots/4_suggestions.png) |

### Please elaborate why you wrote this app. Please highlight the unique functions it provides over other similar apps in F-Droid.

HONOR phones have no built-in way to use standard Android icon packs. As far as I know, no other app on F-Droid creates HONOR / MagicOS themes. It can export a whole pack or only installed apps, suggests icons for apps the pack doesn't cover, and keeps wallpapers, fonts and other parts of a theme intact when editing it.

The result is only useful on HONOR / MagicOS phones. It is tested on an HONOR Magic V5 with MagicOS 10 and 11.

## Checklist

### Policy

* [x] The app complies with the [inclusion policy](https://f-droid.org/docs/Inclusion_Policy). **About the 6 months of public development:** the repository dates from 2026-10-07, so the app is younger than that. I'm asking for the exception for authors who maintain other apps on F-Droid: I also maintain [ThystTV](https://f-droid.org/packages/com.tzii.thysttv/) (`com.tzii.thysttv`, added in !60245).
* [x] The original app author has been notified (and does not oppose the inclusion). I'm the author.
* [x] The upstream app source code repo contains the app metadata in a Fastlane folder structure: `en-US` and `it-IT` texts and changelogs, with the icon and screenshots in `en-US`.

### Docs

* [x] Please read [the guide](https://gitlab.com/fdroid/fdroiddata/-/blob/master/CONTRIBUTING.md) first if this is your first contribution.
* [x] Please make sure your metadata follows the best practice in [our templates](https://gitlab.com/fdroid/fdroiddata/tree/master/templates).
* [x] Please read the [Build Metadata Reference](https://f-droid.org/docs/Build_Metadata_Reference/) and make sure your metadata is valid.
* [x] Please read the [Quick Start Guide](https://f-droid.org/en/docs/Submitting_to_F-Droid_Quick_Start_Guide/).

### Merge Request Setup

* [x] The title of this merge request should follow "New app: app name" format.
* [x] Please make sure your fdroiddata fork is public and your branch is not protected.
* [x] Please read [our Git guide](https://gitlab.com/fdroid/wiki/-/wikis/Tips-for-fdroiddata-contributors/Git-Usage) if you don't know how to rebase your branch.
* [x] All related fdroiddata and RFP issues have been referenced in this merge request. There are none.
* [x] Please only submit one app in one MR.

### Metadata

* [x] Metadata must be put in `metadata/<applicationId>.yml`.
* [x] Metadata must be a valid YAML file.
* [x] Metadata must use LF as line ending.
* [x] Don't add summary/description/changelog/images or anything that should be provided in upstream repo.
* [x] Releases are tagged and auto update is enabled. The tag pattern skips `-rc` and `-debug` tags.
* [x] There is an issue tracker and contact info of the author: https://github.com/tzii/magic-themer/issues
* [x] An AuthorName must be added.
* [x] External repos are added as git submodules instead of srclibs. There are none.
* [x] Enable Reproducible Builds. `Binaries` and `AllowedAPKSigningKeys` are set. For 0.9.0, `fdroid build` on Linux with JDK 21 matched the published APK, which was built on Windows: https://github.com/tzii/magic-themer/blob/main/docs/FDROID.md
* [x] Setup abi split if the APK is large. Not needed: about 2 MB, with no native code.
* [x] Only the latest versions should be kept in the metadata before it's merged.
* [x] Don't add any disabled versions in the metadata.
* [x] The `commit` field should be the full hash.
* [x] Choose exact categories from the list: `Theming`.

**AI disclosure:** I develop this app with the help of AI coding tools, for both code and documentation. I test it on my own HONOR phone, and I'm responsible for the code, its licensing and its maintenance.

### Pipeline

* [ ] All pipelines should pass.
* [ ] All warnings and errors in the Reports tab should be fixed or explained.
* [x] F-Droid CI runners are under GitLab's FOSS program, so there's no need for you to pay for any CI time.

---------------------

/label ~"New App"
```

## 3. After opening it

1. Watch the `fdroid build` job. Success includes the line `compared built binary to supplied reference binary successfully`. Then tick the two Pipeline boxes.
2. If it fails on SDK Platform 37 or on the APK comparison, use the fixes in [`docs/FDROID.md`](../FDROID.md#f-droid-build-environment).
3. If a reviewer turns the app down because of its age, the 6-month mark is 2027-04-07.
4. If another version is released before the merge, replace the build entry with the new one instead of adding a second.
