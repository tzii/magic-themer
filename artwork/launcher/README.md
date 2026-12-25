# Magic Themer launcher artwork

The mascot is a little mint ghost holding a four-colour app tile. Since v4 it is
drawn from simple vector shapes defined in `qa/prepare_launcher_icon.py`, so one
design produces every launcher asset. Since v5 every mascot shape is a flat
colour.

- `magic-themer-icon.svg`: full-colour standalone icon showing the central 72dp
  launcher viewport. Square edges let the consuming platform choose its own mask.
- `magic-themer-foreground.svg`: transparent adaptive foreground, 108 x 108 canvas.
- `magic-themer-monochrome.svg`: transparent themed-icon layer, 108 x 108 canvas.

The same script also writes `docs/images/mascot.svg` (the website mascot,
without the star and with a dark outline, so the pale head also reads on the
light theme) and the Android resources
`ic_launcher_background.xml`, `ic_launcher_foreground.xml` and
`ic_launcher_monochrome.xml` in `app/src/main/res/drawable/`.

The background is a radial teal gradient, lightest behind the head
(`@drawable/ic_launcher_background`). The artwork stays within 32dp of the canvas
centre (currently 31.918dp), inside Android's 33dp safe circle. The
script fails if a shape crosses that limit.

The monochrome layer is built with shapely from the same shapes, following the
`MONOCHROME` recipe in the script. Leaf, tail, body, card, paws and head are
layered with 1.5dp transparent gaps between them. The eyes, mouth and four tiles
are cut out, and the eye highlights are kept. Its one path uses even-odd filling
so Android can tint it without losing the character's features.

## Rebuilding

Run `python qa/prepare_launcher_icon.py` from the repository root. Authoring
dependencies are `fonttools` and `shapely`; the app has no new dependencies.
Edit `design()` and the constants above it to change the artwork. Add
`--out DIR` to write every output into `DIR` for experiments instead of the
repository.

`docs/images/icon-256.png` (README and website) and
`fastlane/metadata/android/en-US/images/icon.png` (store listing, 512px) are
renders of `magic-themer-icon.svg`, made at 1024px and downscaled. They reuse the
alpha mask of the previous PNGs so their rounded corners keep the same shape.

## Design history

- v0.6–v0.7: optimized trace of the original illustration.
- v3: hand-built vector redraw. It removed the tall ribbon on the right side,
  gave the mascot a bigger chibi head with a light 7° tilt and bigger glossy
  eyes, plus blush and an open smile. It also lowered the card so the chin no
  longer covers the tiles.
- v4: Gemini 4 Neon refined v3. The head and tuft became one seamless
  silhouette, the paws became mitten shapes hugging the card, and the blush
  became airbrushed gradients. The eyes and tiles are brighter, and the low tail
  tapers into a soft wisp.
- v5 (current): flat two-tone shading instead of gradients, for legibility at
  launcher sizes. The app tile is larger and its colours are stronger. The aura,
  most shines, the second leaf and three of the four stars are gone,
  and a gradient background adds the depth. The original
  v0.6 trace was removed from the repository; it remains in Git history.

## Verification — 25 December 2026 (v5)

- The generated VectorDrawables were converted back to SVG and rendered; the
  result matches the SVG artwork exactly.
- Inspected at 32, 48, 64, 96 and 420px with circular and rounded-square masks,
  plus the themed icon in light and dark at 48 and 200px.
- Not yet checked on an emulator or in the HONOR launcher on the physical phone.
