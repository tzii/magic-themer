# Draft — XDA Developers (HONOR Themes / Apps & Games)

**Title:** [APP][8.0+][FOSS][NO-ROOT] Magic Themer v0.8.0 — Convert Any Installed Android Icon Pack into Native HONOR MagicOS (.hnt) Themes (No Force-Stop on MagicOS 11)

---

## Overview

**Magic Themer** (`com.tzii.magicthemer`) is a free, open-source (GPL-3.0), 100% offline Android utility that reads icon packs already installed on your device (Nova, ADW, Lawnchair, Smart Launcher, CandyBar/Blueprint dashboards) and packages them into native HONOR `.hnt` / `.hwt` icon themes. You apply the result directly in **HONOR Themes → Customize → Icons** — no root, no Shizuku, no third-party launcher required.

- **APK size:** ~1.9 MB (R8-shrunk, reproducible release build)
- **Permissions:** Zero `INTERNET` permission, zero broad storage permission (uses SAF), zero analytics/telemetry.

---

## Technical Findings & Verification (MagicOS 11 Ground Truth)

To make Magic Themer reliable on real devices rather than guesswork, we documented the MagicOS 11 theme loader (`docs/RESEARCH.md`) on an **HONOR Magic V5 (`MBH-N49`, MagicOS 11.0.0.136 EEA / Android 17)** and validated every change with automated harnesses (`qa/`):

1. **Eliminated the Force-Stop workaround (10/10 verified):**
   - HONOR Themes (`com.hihonor.android.thememanager`) has no `FileObserver` on `/sdcard/HONOR/Themes/`. Resuming its warm task skips scanning, which is why new `.hnt` files stayed invisible until Force Stop.
   - Launching exported `com.hihonor.android.thememanager/.PageActivity` with `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TASK` re-triggers `PageActivity.onCreate()` → `ThemeHelper.startScanThemeTask()` on the warm process.
   - **Measured:** **10/10** consecutive brand-new `.hnt` archives indexed in **2.52s–6.67s** while HONOR Themes remained on the same PID (`4280`).
2. **30-pack real-world corpus benchmark (6 paid + 24 F-Droid/IzzyOnDroid FOSS packs):**
   - **30/30 packs passed, 0 crashes, 185,377 / 185,377 exported PNGs verified 192×192 and non-blank** (including all 5 Arcticons variants cleanly capped at 19,949 icons + 31 daily calendar sprites under HONOR's verified 20,000-entry inner `icons` ZIP limit with installed apps prioritized first, Lawnicons at 13,946, Delta at 14,920, Cuscon at 6,951 + 31 daily sprites, Verticons Pro at 7,910, Chic at 7,386, Enix at 5,000).
   - Fixed blank-placeholder fallback assets (`iconback.png` in Blueprint packs like Enix/Chic) that previously generated blank `icon_mask.png` / `icon_background_0.png` entries.
   - **Dual-display post-reboot coverage (Magic V5):** **111/111 (100.0%)** on the cover display (`1060×2376`) and **104/106 (98.1%)** automated (visually 100%, including automatic day rollover `13 → 14`) on the unfolded inner display (`2172×2352`) after reboot.
   - Exports all 31 per-day calendar sprites (`dynamic_icons/com.android.calendar/calendar1.png`…`calendar31.png`) directly from `<calendar>` packs so HONOR's `DynamicIconDrawer.createBitmap` displays the pack's authentic artwork for today's day of the month (with ghost-free background reconstruction as fallback for incomplete packs).
3. **HONOR-specific filename & cache fixes:**
   - Default export filenames are sanitized to `[0-9A-Za-z_ ]` so HONOR Themes' filename check never falls back to `<timestamp>.hwt`.
   - Re-exports with the same title bump 3-part `<version>` (`12.0.1` → `12.0.2`) so `.cache` refreshes cleanly.
   - Flags unthemeable apps (`resources.arsc` package mismatch and framework-hardcoded `"shortcut"` / `".cts"` exclusions).
4. **Architecture:**
   - Retained `MainViewModel` screen state keeps exports running cleanly across fold/unfold, dark mode, rotation, font scale, and locale changes.

---

## Community Device Testing Matrix (Help Wanted!)

We're collecting real-device compatibility reports across HONOR models and MagicOS versions (8 / 9 / 10 / 11). Magic Themer includes **Menu → Report result** which formats a plain-text summary (device model, build ID, Android API, pack name, mapped/exported counts) that you review and paste here or submit as a GitHub Issue.

Please reply with your **Report result** output (especially Magic 6/7 series, Magic V2/V3/V5, HONOR 90/200/400, and Chinese vs Global ROMs)!

---

## Downloads & Source

- **GitHub Repository & Releases:** https://github.com/tzii/magic-themer
- **Technical Research Spec (`docs/RESEARCH.md`):** https://github.com/tzii/magic-themer/blob/main/docs/RESEARCH.md
- **Project Website:** https://tzii.github.io/magic-themer/
- **License:** GNU GPL v3.0 (reproducible build verified; F-Droid recipe prepared + one-tap **Get it on Obtainium** badge in README)
