# TODO

Known gaps in the MVP, most important first within each group. Nothing here blocks playing
Level 1 on the desktop.

## Not verified

- **Physical Android device.** The APK was run only on an Android 15 x86_64 *tablet* emulator
  through ARM translation. Not checked: a real phone, a phone-sized Android screen, performance
  on real hardware, pinch-zoom on a real touchscreen (the pinch handler has never received a
  real gesture), rotation, and going to the background and back.
- **`gluonfx:install` / `gluonfx:nativerun`.** The APK was installed with `adb install` instead.
- **Release-signed APK / AAB.** Only the debug build was made. No keystore is configured.
- **Windows and macOS packages.** `mvn -Pdesktop package` was run on Linux x86_64 only.
- **Keyboard shortcuts** (`Space`, `P`, `1`, `2`, `4`, `T`) and **press-and-hold on the
  steppers** are implemented but not covered by the UI smoke test, which fires button actions.
- **Mouse-wheel zoom and drag-to-pan on the desktop** are implemented; only tap-to-select is
  asserted by the smoke test. (A swipe did pan the map on the Android emulator.)
- **A full 28-minute session played by hand.** Whole weeks were played by the scripted smoke
  test with fast-forward; real-time play was checked for a few seconds at 1x and 4x, and for
  about a minute at 4x on the emulator.

## Android

- **Safe-area insets are a fixed allowance** (28 px top, 24 px bottom, `--insets` to change).
  JavaFX on Android draws edge to edge and does not report the real insets; a device with a tall
  camera cut-out needs more. Proper fix: read `WindowInsets` (Gluon Attach Display service).
- **No lifecycle handling.** The simulation is not paused when the app is backgrounded, and
  nothing is saved; a killed app restarts at the briefing.
- **Java 17 on Android, Java 25 on desktop** (DECISIONS.md item 3). Revisit when Gluon Substrate
  supports a newer GraalVM.
- **App icon and launcher art** are Gluon's defaults. Copy the generated
  `target-android/gluonfx/aarch64-android/gensrc/android/` into `src/android/` to customize the
  manifest, icon and orientation.
- **arm64-v8a only.** No 32-bit ARM or x86 APK.

## Game balance and design

- **The roundabout never improves the final score.** With good retiming, adding a roundabout at
  CR 613 (risky, Marlow) scores 67-72 and at Gifflin Commons (supported) 76-77, against 77-78 for
  retiming alone. The brief wants it to be the answer "if needed"; today it is never needed. The
  level needs a variant where retiming tops out below the pass mark (heavier cross traffic at
  CR 613 would do it), then a rebalance with `tools/Calibrate`.
- **Good splits alone pass (71).** Offsets add 8 points but are not required. Raise the pass
  mark or the green-wave weight if coordination should be mandatory.
- **One timing plan for the whole day.** Real corridors run AM, midday and PM plans. The
  alternating-offset solution works because it serves both directions; time-of-day plans would
  add depth.
- **Two-phase signals only.** No protected turn phases, pedestrian phases or actuation.
- **Bike lanes are not offered.** The rule exists in `measures.properties`; the flow model has
  no bicycles, so it is switched off for Level 1.
- **Favorability has no per-district breakdown.** One number covers both towns.
- **No tutorial.** The briefing and the one-line hint under the time-space diagram are the only
  teaching.
- **No sound.**
- **No save or pause-and-resume across launches.**

## Simulation

- **No platoon dispersion.** Platoons stay perfectly tight between signals, which flatters
  good offsets on the longer segments.
- **Jughandle traffic is simplified:** it joins the cross-street queue at once, with no ramp
  storage or ramp travel time.
- **Roundabout capacity uses one smoothed conflicting flow per entry**, not per-lane gap
  acceptance.
- **Induced demand reacts to capacity only**, not to measured travel time, and only on the two
  arterial directions.
- **Widening adds a lane at one intersection's approaches**, not along a segment.

## Presentation

- **All art is placeholder** (ASSETS.md). The stamps say PLACEHOLDER ART on them.
- **Vehicle symbols are approximate.** Each stands for 3 vehicles, so the drawn count can lag the
  model by up to 25 %. Very long queues beyond the drawn approach are summarized by an overflow
  figure at the map edge.
- **Roundabout traffic can briefly overlap.** Signalized intersections showed no overlapping
  symbols in a sweep of 36 one-hour runs; at roundabouts there were about 40 symbol-pair ticks
  (a car entering from the outer lane meeting a circulating car for a second or two), plus a
  few seconds of overlap at the moment an intersection is converted, when cars caught inside the
  new circle drive out. The circle has one circulating lane and no lane discipline.
- **No right turn on red.** Cars wait for green to turn right.
- **Small phone screens are tight.** In portrait the map opens zoomed out far enough to show the
  cross street, so car symbols are about 5 px until you zoom in.
- **The map repaints fully at 10 fps.** Fine on the desktop and the emulator; unmeasured on a
  low-end phone. If needed, cache the static layer (paper, grid, roads) in an off-screen image.
- **The dark theme is derived automatically.** Only `night` has a hand-picked dark value; the
  others may deserve tuning once final art exists.
- **Text is English only and upper-case by convention;** strings are in the Java sources, not a
  resource bundle.
- **No accessibility pass** beyond contrast checks: no screen-reader labels, and level of
  service is shown by letter as well as colour but queues are colour-only.

## Engineering

- **Nothing is committed.** The work is in the working tree (see DECISIONS.md item 34).
- **No CI.** `mvn test` is headless and ready for it; the UI smoke test needs `xvfb-run`.
- **`Calibrate search` takes about 6 minutes** and is single-threaded.
- **Build warnings:** Maven prints `sun.misc.Unsafe` warnings from its own Guava on JDK 25, and
  class-path test runs print "Unsupported JavaFX configuration". Both are harmless.
- **Toolchain downloads live outside the repo** in `~/.gluon` (about 6.6 GB). Two items there
  are no longer needed and can be deleted: `~/.gluon/graalvm-dl/` (download archives) and
  `~/.gluon/graalvm/graalvm-java23-linux-amd64-gluon-23+25.1-dev` (the GraalVM that cannot
  build for Android).

## Out of scope by design (extension points only)

Procurement bidding, corruption, bonds and debt, reprimands, multiplayer. See `game/ext/` and
DECISIONS.md items 8 and 9.
