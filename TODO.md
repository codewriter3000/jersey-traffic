# TODO

Known gaps in the MVP, most important first within each group. Nothing here blocks playing
Contracts 1 to 3 on the desktop.

## Not verified

- **Physical Android device.** The APK was run only on an Android 15 x86_64 *tablet* emulator
  through ARM translation. Not checked: a real phone, a phone-sized Android screen, performance
  on real hardware, pinch-zoom on a real touchscreen (the pinch handler has never received a
  real gesture), rotation, and going to the background and back.
- **`gluonfx:install` / `gluonfx:nativerun`.** The APK was installed with `adb install` instead.
- **Release-signed APK / AAB.** Only the debug build was made. No keystore is configured.
- **Windows and macOS packages.** `mvn -Pdesktop package` was run on Linux x86_64 only.
- **The crash scene by hand.** It was watched in screenshots from the scripted smoke test and
  for about half a minute at 1x on the Android emulator, not played through by a person. The
  moment of the collision itself lasts 2 to 3 traffic seconds (under half a second at 1x) and
  was only seen in still frames.
- **The road editor by hand, and on a touchscreen.** Contract 3's editor was driven by the
  scripted smoke test with synthetic mouse events (taps on the road, badges and corners, a
  grip dragged out and back) at desktop and phone window sizes. Nobody has dragged a grip
  with a mouse or a finger, and the green tint under the mouse was only seen in a
  screenshot. On a phone the road is a few pixels wide: a tap on it adds a lane where a
  finger may have meant to pan or select, so try it there.
- **Contract 3 and the editor on Android.** The Java 17 compile guard passes
  (`mvn -Pandroid compile`), but the APK was not rebuilt or run on the emulator after this
  round of work.
- **Keyboard shortcuts** (`Space`, `P`, `1`, `2`, `4`, `8`, `T`) and **press-and-hold on the
  steppers** are implemented but not covered by the UI smoke test, which fires button actions.
- **Mouse-wheel zoom and drag-to-pan on the desktop** are implemented; only tap-to-select is
  asserted by the smoke test. (A swipe did pan the map on the Android emulator.)
- **A full session played by hand** (56 minutes at 1x, 28 at 2x). Whole weeks were played by the scripted smoke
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
- **Stages of your own only in Contract 3.** Contracts 1 and 2 keep two-phase signals. No
  pedestrian phases or actuation anywhere.
- **Contract 3's slip lane is the margin, not a requirement.** In step, with Mill Lane's
  lanes and Ferry Rd's left-turn lanes, scores 69-70 against a pass mark of 70: renewed on
  some seeds without the Depot Rd slip lane. A green arrow at Ferry Rd adds nothing over the
  bays alone. Raise the left-turn share or the truck stream if either should be required.
- **Only the state route's lanes can be redrawn.** Cross streets keep their lanes and their
  left-turn lane; they take slip lanes, heads and stages only.
- **The editor has no undo.** DISCARD DRAFT goes back to the road in the field; single steps
  are undone by hand. Drafts are lost when the contract ends.
- **A rebuild cannot be changed or cancelled once ordered,** and an intersection in a work
  zone cannot be drawn up again (not even its stages) until it opens.
- **Bike lanes are not offered.** The rule exists in `measures.properties`; the flow model has
  no bicycles, so it is switched off for Level 1.
- **Favorability has no per-district breakdown.** One number covers both towns.
- **The tour explains; it does not coach.** Contract 1's guided tour shows every control and
  readout, but nothing watches play afterwards to point out a missed green wave or a cycle
  that is too short. Contract 2 has no tour of its own: its crash scene and safety readout are
  explained only by the briefing.
- **No sound.**
- **No save or pause-and-resume across launches.** For the same reason Contract 2 is not
  locked behind Contract 1: the briefing lets you pick either.
- **Contract 2 has one good answer and one fair one.** A roundabout at Hollow Brook renews
  (favorability 63-69, 4.1 crashes a year); realignment plus the safety upgrade just renews
  (58-64, 6.2). Each alone fails the crash limit. Signal retiming barely matters there, so the
  contract does not use the skills Contract 1 taught.
- **Only three contracts.** `levels/contracts.properties` lists them; another needs only a new
  properties file. Contract 3 has no successor.
- **The tour does not cover the road editor.** Contract 3's briefing names the DESIGN tab and
  the panel carries a hint under each tool; nothing walks the player through it.

## Simulation

- **No platoon dispersion.** Platoons stay perfectly tight between signals, which flatters
  good offsets on the longer segments.
- **Jughandle traffic is simplified:** it joins the cross-street queue at once, with no ramp
  storage or ramp travel time.
- **Left turns on the undivided road (Contract 2) are a capacity factor,** not gap acceptance:
  an approach loses capacity in proportion to its left-turn share (one left-turner counts as
  4 through cars) whatever the oncoming flow is. No left-turn lanes or protected phases.
- **The crash scene's flow is two fixed factors** (`scene.passFactor`, `scene.crossFactor`),
  set to match what the picture manages. Traffic does not divert to other routes or leave
  early, and the queue's effect on drivers' patience is only what congestion already costs.
- **Roundabout capacity uses one smoothed conflicting flow per entry**, not per-lane gap
  acceptance.
- **Induced demand reacts to capacity only**, not to measured travel time, and only on the two
  arterial directions.
- **Widening adds a lane at one intersection's approaches**, not along a segment.
- **Two flow models.** Intersections the player can redraw (Contract 3) use lane groups,
  gap-seeking left turns, bays and lane drops; Contracts 1 and 2 keep the older
  capacity-factor model so their balance did not move. They should be one model.
- **Left turns that give way are coarse.** None while the oncoming queue discharges, a fixed
  quarter of a lane's rate afterwards whatever the oncoming flow, two sneakers on yellow.
- **A new through lane opens all at once** when the work zone clears; a rebuild's work zone
  slows only its own intersection, not the length of road being paved.
- **Crashes are dramatized.** Crash events happen 20 times as often as the predicted yearly
  rate (`events.compression` in `safety.properties`), so a few happen in a week. The predicted
  rate on the HUD and in the renewal terms is the real model; the events are not.
- **The crash model covers one kind of site.** One HSM-style SPF for a four-leg signalized
  intersection, with crash modification factors for skew, roundabout, safety upgrade and
  cameras. No segment crashes, no pedestrian crashes, no severity levels beyond "injury".
- **Skew does not reduce capacity.** A skewed crossing is longer to clear in real life; here
  it only raises the crash rate.

## Presentation

- **All art is placeholder** (ASSETS.md). The stamps say PLACEHOLDER ART on them.
- **The drawn traffic is approximate.** Every vehicle is drawn, but cars may run up to 3 vehicles
  per lane ahead of the model's discharge count, so the drawn total can exceed the model's by up
  to about 40 % for a moment. Very long queues beyond the drawn approach are summarized by an overflow
  figure at the map edge.
- **Cars can briefly overlap in a few places.** A sweep of 12 one-hour runs per layout found no
  overlapping cars at signals and jughandles. At the two-lane roundabout there were about 35
  car-pair ticks in 64,000 entries: an entering car meets a circulating car that braked hard
  for another car cutting in. At an intersection widened to 3 lanes there were about 10, where
  the extra lane merges into 2 inside the intersection: there is no lane-drop taper beyond it
  yet. There is also a few seconds of overlap at the moment an intersection is converted, when
  cars caught inside the new circle drive out.
- **Some road details are left out.** No right-turn lanes or lane-use arrows on the state
  route in Contracts 1 and 2, no sidewalks, no curb ramps, and no MUTCD signs besides STOP. A
  roundabout's splitter islands follow the cross street's left-turn widening, so they are
  longer than usual (about 65 m). STOP signs and signal heads are drawn larger than life.
- **Skewed legs are stretched.** The drawing tilts the cross street by stretching it along
  its length (1.31 times at 40 degrees) so lanes keep their true width. Cars on a tilted leg
  therefore look a little faster and further apart than on a square one.
- **Realignment makes the drawing jump.** When the work order completes, the crossing snaps
  from 40 degrees to its new curve; there is no animation (only rebuilds from the road editor
  are drawn going in). The camera's pan limits are not recalculated after the change.
- **A rebuild is drawn going in, but traffic ignores it.** The new layout is revealed from the
  intersection outwards over the 24 hours; cars keep to the old lanes until it opens, so
  where a lane is being taken away they drive over fresh hatching for a day. The new signal
  heads appear only when it opens.
- **A preview hides the traffic** while the game runs on underneath it. It shows the layout
  only: no estimate of what the measure would do to queues or crashes on the map.
- **Slip-lane islands are plain triangles,** with no rounded noses, and a slip lane's
  give-way line is drawn but no YIELD sign.
- **Pedestrian signals at a staged signal follow the two-phase timing,** so with a left-turn
  stage the WALK can come up a few seconds early.
- **The editor's handles assume a square crossing.** Contract 3 has no skew; on a skewed
  crossing taps are mapped back through the warp only approximately.
- **Work-zone labels can cover district names** under an intersection.
- **A skewed crossing has one overlap.** A sweep of 12 one-hour runs found one car-pair tick
  of overlap, during a lane change on the tilted north leg.
- **Crash labels can cover other labels** on a phone screen, for example the street name.
- **Only the demonstration crash gets police and a tow truck.** Later crashes from the crash
  model are still the two-car sketch with a label, and block a lane by a flat factor.
- **The demonstration crash is staged with what traffic there is.** With the shipped timings,
  two cars already on the road collided in all 13 seeds tried. If the player retimes Hollow
  Brook's signal in the first hour the traffic differs, and a fallback may be used instead:
  the hitting car is put on the road a few seconds upstream, or, if the green runs out, the
  wrecks appear in place without a collision. The fallbacks are in the code but no test
  forces them.
- **The crash scene is drawn for a four-lane state route under a signal.** That always holds
  in Contract 2's first hour (nothing can be built that fast). A level that scheduled a
  scene elsewhere would get the model's timetable and backup but no wrecks, police or tow
  truck in the picture.
- **Emergency vehicles keep the game's two time scales.** Like every vehicle they move in
  traffic seconds while the clock runs 20 times faster, so the police cars are in sight on
  the side street for most of the "10 minutes" and take about 9 of them to drive it.
- **The camera move to the crash cannot be switched off,** and it does not zoom back out
  afterwards.
- **No right turn on red.** Cars wait for green to turn right, unless there is a slip lane.
- **Pedestrian signals are scenery.** They count down correctly for the signal timing, but
  there are no pedestrians, no push buttons and no pedestrian phase in the model.
- **Signal hardware is generic.** Every signal gets the same mast-arm layout and the cabinet
  on the same corner. There are no span-wire signals, no regulatory signs on the arms (NO LEFT
  TURN at the jughandle intersections, LEFT TURN YIELD ON GREEN on Route 74), and no
  near-side heads.
- **Small phone screens are tight.** In portrait the map opens about 400 m across, so a car is
  about 8 px long until you zoom in.
- **The map repaints fully at the display rate while the game runs** (about 60 fps; 10 when
  paused). Measured on the desktop under Xvfb (62 fps); not measured on the Android emulator or
  any phone, where it costs battery and heat. If a phone cannot keep up, the sim is unaffected
  (it runs on its own clock) and only the frame rate drops. Fixes if needed: cache the static
  layer (paper, grid, roads) in an off-screen image, or cap the repaint rate on mobile.
- **The dark theme is derived automatically.** Only `night` and the pavement-marking paints have
  hand-picked dark values; the others may deserve tuning once final art exists.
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
