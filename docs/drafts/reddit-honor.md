# Draft — r/Honor

**Title:** Magic Themer v0.8.0 — Use any Android icon pack on the stock HONOR / MagicOS launcher (no root, no Force Stop on MagicOS 11, free & open source)

---

Hey r/Honor!

If you like MagicOS's stock launcher (especially on foldables like the Magic V3/V5 where third-party launchers break cover/inner layouts) but miss Play Store or F-Droid icon packs like Arcticons, Delta, Lawnicons, Enix, or Verticons, I've been building **Magic Themer** — a free, open-source (GPL-3.0), 100% offline app (~1.9 MB, **zero internet permission**) that turns your installed icon packs into native `.hnt` icon themes you apply straight inside **HONOR Themes → Customize → Icons**.

### What's new & actually measured on a real Magic V5 (MagicOS 11)
Instead of guessing, I audited HONOR Themes / Launcher on my Magic V5 (`MBH-N49`, MagicOS 11 EEA) and tested everything with automated scripts in the repo:

- **No more Force Stop workaround on MagicOS 11 (10/10 verified):** Tapping **Open Themes** inside Magic Themer now refreshes HONOR Themes' local scan automatically in ~2.5–6.7 seconds without killing the app.
- **Tested on 30 real icon packs (6 paid + 24 F-Droid/FOSS):** **30/30 passed, 0 crashes, 185,377 / 185,377 exported PNGs verified 192×192 and non-blank** — including huge packs like Arcticons (prioritizing your installed apps cleanly within HONOR's 20,000-icon archive limit, plus all 31 daily calendar sprites), Cuscon, Lawnicons, Delta, Verticons Pro, Chic, and Enix.
- **Dual-display post-reboot coverage verified on Magic V5:** **111/111 (100.0%)** on the cover screen and **104/106 (98.1%)** automated (visually 100%) on the unfolded inner screen *after reboot*, with the live calendar rolling over automatically from day `13 → 14`.
- **Authentic per-day live calendar & unmatched-app styling:** Exports the icon pack's real 31 daily calendar icons (`calendar1.png`–`calendar31.png`) straight into HONOR Calendar so today's date uses the pack's actual artwork and typography (even on frameless packs like Arcticons!), and rejects blank placeholder masks/backgrounds from Blueprint packs.
- **Real gap-filling & editing:** Toggle **Original icons** to see what's actually covered, pick offline suggestions for missing apps, or edit existing `.hnt` themes non-destructively (themes from elsewhere are never overwritten; your own can be updated).
- **Fold/unfold & dark-mode safe:** Active exports keep running in a retained `ViewModel` if you fold/unfold or rotate mid-export.

### Help test on other HONOR phones!
So far this is proven on a **Magic V5 (MagicOS 10 & 11 EU)**. I'd love to confirm compatibility across more HONOR devices (Magic 6/7 Pro, Magic V2/V3, HONOR 200/400, MagicPad, CN vs Global ROMs).

The app has a built-in **Menu → Report result** button that generates a short plain-text report (model, MagicOS build, pack name, icon counts) — **nothing is sent automatically**, you review it and copy/paste it here or open a GitHub issue.

- **GitHub, Obtainium & APK Download:** https://github.com/tzii/magic-themer (includes one-tap **Get it on Obtainium** badge)
- **Project Website (before/after screenshots):** https://tzii.github.io/magic-themer/
- **F-Droid / Reproducible Build Info:** https://github.com/tzii/magic-themer/blob/main/docs/FDROID.md
