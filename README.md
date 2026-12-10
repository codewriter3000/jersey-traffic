# Jersey Traffic

A single-player traffic-engineering puzzle game. You are the Chief Highway Engineer of a
fictional state DOT, working contract by contract. Each contract runs one working week, Monday
morning to Friday 21:00. When it closes, the State renews it only if you met its terms, and the report card is
stamped RENEWED or NOT RENEWED.

- **Contract 1, Route 61:** four congested signalized intersections through the Borough of
  Marlow and Gifflin Township. Retime the signals (cycle length, main-street split, offset),
  convert an intersection to a roundabout if you must, and keep the public on your side.
- **Contract 2, Route 74 at Hollow Brook Rd:** a county road that crosses the state route at
  50 degrees, 40 degrees off square, with 41 crashes in three years. Route 74 is an older
  undivided road without jughandles, so drivers turn left across oncoming traffic. In the first
  hour one of them is hit: police direct traffic round the wrecks and a tow truck clears them,
  and you watch what a crash does to a rush hour. More crashes happen during play and block a
  lane. Bring predicted crashes there down to 7 a year or fewer and keep the public behind
  you: realign the road, build a roundabout, or try the cheaper fixes.

- **Contract 3, Route 58 from Halsey to Port Arden:** five signals that were each timed on
  their own, a one-lane pinch at Mill Lane, heavy left turns with nowhere to wait at Ferry Rd,
  and a stream of trucks round one corner at Depot Rd. Put the signals in step, then redraw
  the road in the **road editor**: add and remove lanes, drag out turn lanes, build slip lanes,
  hang doghouse or arrow heads and write the signal's stages yourself. Each rebuild takes 24
  hours and goes in on the map as you watch.

Renewing a contract offers the next one; all three can also be picked on the briefing.
Placeholder art.

![Play screen](docs/evidence/desktop-play-light.png)

## Requirements

| For | You need |
|---|---|
| Desktop build, tests, run | JDK 25, Maven 3.9+ |
| Desktop package | The same JDK (uses its `jlink` and `jpackage`) |
| Android APK | Linux x86_64 host, plus Gluon GraalVM **22.1.0.1 (Java 17)**. See [Android](#android). |

JavaFX comes from Maven Central; nothing else needs installing.

## Run on the desktop

```
mvn javafx:run
```

Options go through `-Djavafx.args`:

```
mvn javafx:run -Djavafx.args="--theme=dark --size=800x360 --skip-briefing"
```

| Option | Effect |
|---|---|
| `--theme=dark` | Start in the dark theme (switchable at any time in the app) |
| `--size=WxH` | Window size, for example `390x844` to try a phone layout |
| `--level=level2` | Start on Contract 2 (`level3` for Contract 3; default `level1`) |
| `--skip-briefing` | Open straight into play |
| `--insets=TOP,BOTTOM` | Padding kept clear for phone system bars (default `28,24` on Android, none on desktop) |

## Playing

**New here?** Press TAKE THE TOUR on Contract 1's briefing. The guided tour stops at every
control and readout on the play screen, dims the rest and says what it does, with three small
things to try on the way. The contract stays paused throughout, and everything is put back
afterwards. The `?` button on the top bar runs the tour again; Esc leaves it.

- **Top bar:** pause (`II`), `1x` / `2x` / `4x`, `>>24H` (fast forward a whole day in 5
  seconds, easing back to 1x; on the last day it runs to the close, and the button turns red
  and its hover text warns you), the clock, congestion index,
  favorability against the pass mark, funds (and on Contract 2, predicted crashes a year at
  Hollow Brook Rd against the limit), `?` for the guided tour (Contract 1), and the light/dark switch. Under them, the **contract
  strip**: when the contract closes, a schedule bar from Monday to Friday with the time gone
  filled in, the time left, and whether the contract would be renewed if it closed now
  (`RENEWAL: ON TRACK`, or `RENEWAL AT RISK` with the term you are missing).
- **Map:** tap an intersection to select it. Drag to pan; mouse wheel, pinch, or the `-` `+`
  `FIT` buttons to zoom. `<` and `>` in the inspector select and glide to the neighbouring
  intersection; tap or drag the key map (top left) to jump along the corridor. The letter on
  each intersection is its level of service (A to F); a red line along an approach is its
  queue. Every vehicle is drawn, and each stays on screen from the edge of the map, through
  queues and intersections, to the edge of the map. Cars move off a green as a start-up wave,
  slow down for turns, change lanes, turn left from the cross streets' left-turn lanes, and
  yield at roundabouts. Each signal is drawn as a real installation: mast arms with a head over
  every lane, flashing-yellow-arrow heads over the left-turn lanes, pedestrian countdown signals,
  street-name signs and the controller cabinet. Zoom in to read them. On Route 61 state-route left-turners use the jughandle ramps, stop at
  the STOP sign where the ramp meets the cross street, and turn left when there is a gap. On
  Route 74, which has no median and no jughandles, they pull into the middle of the
  intersection and wait for a gap in oncoming traffic while the cars behind go round. Everything
  is drawn to scale (the corridor is about 2.5 km between the first and last signal), with
  FHWA / AASHTO lane, shoulder and curb dimensions, MUTCD pavement markings and AASHTO design
  vehicles.
- **TIMING tab:** steppers edit a *draft* plan (press and hold to repeat). The time-space
  diagram shows all drafts: bars are main-street green, slanted lines are platoons. Nothing
  changes on the street until you press ISSUE WORK ORDER ($4,000 per signal).
- **MEASURES tab:** the district's demographics and the measures on offer, each marked
  AVAILABLE or AVAILABLE BUT RISKY. Picking one shows the price, the work-zone time and the
  odds of a cost overrun or organized pushback, and **the map shows a preview of the road as
  the project would leave it** (a roundabout in place of the signal, the extra lane, the
  realigned street) under a PREVIEW banner. Nothing is built until you press CONFIRM ORDER;
  CANCEL puts the live road back.
- **DESIGN tab (Contract 3 on):** the road editor, described below.
- **LOG tab:** the revision table of everything you ordered and what came of it.
- **Keyboard (desktop):** `Space` or `P` pause, `1` `2` `4` speed, `F` fast forward, `T` theme. In the
  tour: right arrow or `Enter` next, left arrow back, `Esc` end.

A contract is about 56 minutes at 1x, 28 at 2x and 14 at 4x; fast forward skips a day in 5
seconds. At 1x a 60 s signal cycle
takes 10 real seconds.

**Renewal.** Contract 1 is renewed if public favorability is 65 or more when it closes.
Contract 2 needs favorability of 58 or more and predicted crashes at Hollow Brook Rd of 7.0 a year
or fewer. Contract 3 needs favorability of 70 or more. The report card lists each term as MET or NOT MET. The last line of the revision table
records the decision. A renewed contract offers NEXT CONTRACT (or REPLAY on the last one). One
that is not renewed offers RETRY, which starts again at once with fresh demand noise and dice.

**Crashes (Contract 2).** Predicted crashes a year follow the Highway Safety Manual method. A
safety performance function of the traffic on both roads is multiplied by crash modification
factors for the skew and for each countermeasure in place. Crash events happen at 20 times the
predicted rate, so a contract week shows a few months of crashes. Each crash scene cuts the
intersection's discharge to 70 % for 24 to 90 minutes and costs goodwill. The fixes on offer:

| Measure | Price | Work zone | Crashes at Hollow Brook |
|---|---|---|---|
| Roundabout conversion | $800K | 16 h | 14.2 -> 4.1 a year (squares the crossing too) |
| Realign cross street | $1.10M | 24 h | 14.2 -> 7.8 (the street keeps its ends and curves in to meet the route square) |
| Signal safety upgrade | $120K | 4 h | x 0.80 |
| Red-light cameras | $60K | none | x 0.90, and tickets |

**The demonstration crash (Contract 2).** Within the first clock hour (about 06:47 with the
default timings) a driver turning left off Route 74 at Hollow Brook Rd pulls out in front of an
oncoming car. The map closes in on it by itself. What follows runs to the clock:

| When | What happens |
|---|---|
| The crash | Two wrecks block both inside lanes. The signal keeps running. Traffic on Route 74 squeezes past in the outside lanes one car at a time; nobody turns left. |
| 10 minutes later | Two police cars arrive down the side street, an officer takes each side of the wrecks, flares go down, the signal goes to flashing red, and drivers go when the officers send them. |
| 30 minutes later | The tow truck is in place. Officers hold all traffic while it winches both cars on (4 minutes) and drives off west. |
| Then | The intersection reopens, the signal takes over again, the police leave, and the backup (about 20 vehicles each way on Route 74) drains. |

The LOG tab records each step. The crash counts against the safety score like any other.

**The road editor (Contract 3).** The DESIGN tab stops the clock, hides the traffic and puts a
*draft* of the road on the map. Nothing is built until you confirm. Three
tools, each usable on the map or from the panel:

| Tool | On the map | In the panel |
|---|---|---|
| LANES | Tap the road anywhere between two intersections to add a lane on that side, all the way between them (under a mouse the new lane is tinted green first). Each stretch shows `- n +` beside it; a `-` on a lane at the selected stop line takes that lane out. Drag a round grip back from the stop line to pull out a left-turn lane (median) or right-turn lane (kerb), 15 to 150 m; drag it back to the stop line to remove it. | Steppers for through lanes and each turn lane, eastbound and westbound |
| SLIP LANES | Tap a corner to add or remove the slip lane round it. | One button per approach |
| SIGNALS | The picked stage is drawn as arrows through the intersection: green runs free, dashed amber gives way. Tap a head's label to change it. | The head over each turn (SHARED, DOGHOUSE, FLASHING ARROW, PROTECTED; RIGHT ARROW), and the stages: L/T/R buttons per approach, a share of the green, UP, X, ADD A STAGE, ADD LEFT-TURN PHASE |

A lane belongs to the intersection it runs up to, so a tap on a stretch of road changes that
intersection's draft and selects it. The map shows every draft at once.

Under the tools the draft is priced item by item, and anything that stops it being built is
listed in red (for example a stage that gives the state route and the cross street green
together). CONFIRM orders it, and CONFIRM ALL DRAFTS orders the drafts for every intersection
in one press:

| Item | Price |
|---|---|
| Mobilisation and work zone (once per rebuild) | $40K |
| Through lane, per 100 m of approach (removing one: $15K) | $70K |
| Left-turn lane | $60K + $1,500 a metre |
| Right-turn lane | $40K + $1,200 a metre |
| Slip lane | $180K |
| Left-turn head / right-turn head | $25K / $15K |
| New stages or shares | $12K |

Anything that moves pavement or hangs a head is a **24 hour work zone** at 60 % capacity. The
new road is drawn going in from the intersection outwards, with barrels at the paving front
and the share built under the intersection; traffic moves onto it when the work zone clears.
Changing only the stages is a controller job: no work zone, in the field at once. The cycle
length, split and offset of a redrawn signal are still set on the TIMING tab; its stages share
the green that the split gives their street.

A through lane runs the whole approach from the intersection before, so it is the dear item.
Only the state route's lanes and turn lanes can be changed; cross streets take slip lanes,
heads and stages.

## Test

```
mvn test
```

226 tests. They cover:

- the flow model, signal timing (including the pedestrian signals' WALK and countdown) and the congestion metric;
- the undivided road and the crash scene in the flow model (`SceneModelTest`): left turns at
  the signal and what they cost in capacity, the scene's timetable, the forecast following the
  signal until it is fixed, police taking over from the signal, the hold, and the backup;
- the win check, demographic risk and favorability;
- the fast-forward speed curve (`FastForwardTest`): lands on the tick in 5 s, starts and ends at the right speed with no jolt, never runs backwards, and hands out every tick once however uneven the frames;
- the level files, the asset manifest, the palette and skin, and the layering rules;
- the vehicle visualizer: symbols only vanish at the map edge and track the model's counts, and are drawn smoothly between ticks;
  cars never collide at signals, brake before turns, wait mid-intersection to turn left,
  circle the roundabout island, and discharge from a green without stopping again;
- the skewed-crossing drawing (`SkewTest`): the street leans 40 degrees and keeps its true
  lane width, the drawing never folds, cars head along the leaning street and do not collide;
- the crash scene in the picture (`CrashSceneTest`): two cars already on the road collide,
  police arrive at 10 minutes and the tow truck at 30, traffic passes the wrecks in the outside
  lanes one at a time, everyone is held while the tow truck loads, the queue builds and drains,
  and nobody drives through anybody, over 7 seeds;
- the scripted solvers:
  - `SolverTest`, Contract 1: the default timings lose, a known-good retiming wins, and seeded
    headless runs are bit-for-bit repeatable;
  - `ContractTwoTest`: doing nothing and the cheap fixes are not renewed, a roundabout or a
    realignment plus the safety upgrade is renewed, the demonstration crash follows its
    timetable and is logged, ordinary crashes block a lane and clear, crash counts follow the
    prediction, and the contract strip counts down to Friday 21:00;
  - `ContractThreeTest`: the signals start out of step; doing nothing, retiming alone and
    rebuilding without retiming are not renewed; retiming plus the three rebuilds is; each
    step of the answer adds to the score; rebuilds are priced, take 24 hours and open as
    designed; a change of stages alone is immediate;
- the designs of Contract 3:
  - `DesignModelTest` (flow model): stages and their timing, left-turners sharing a lane and
    what a bay and an arrow do for them, lane drops, slip lanes;
  - `DesignVizTest` (picture): cars use bays and slip lanes, obey arrows, never collide, and
    the drawn count tracks the model as built, in step and rebuilt;
  - `DesignEditsTest`: every editor step (lanes, bays, heads, slip lanes, stages, the
    left-turn phase) leaves a design that can be built, the steps reach the contract's
    answer, and previews and drafts are drawn from copies that never touch the live road;
- the curved realignment (`RealignmentCurveTest`): the street's ends stay where they were, it
  meets the route square, bends without a hairpin and keeps its lane width.

One test is skipped by default: the UI smoke test, because it opens windows.

### UI smoke test (opens windows)

```
xvfb-run -a mvn test -Dui.smoke=true -Dtest=UiSmokeTest     # headless Linux
mvn test -Dui.smoke=true -Dtest=UiSmokeTest                 # machine with a display
```

It launches the real app at 1120x700, 800x360 and 390x844 and presses the real buttons through
four whole contracts: Contract 1 renewed, Contract 1 not renewed, Contract 2 with the
demonstration crash and a roundabout, renewed, and Contract 3 retimed and rebuilt in the road
editor, renewed. It checks 151 things per size, and saves close-ups of the signals:

- the guided tour, entered from the briefing: all 28 stops, each on screen with its card inside
  the window and clear of the target; the three try-it steps moving on by themselves; ISSUE refused mid-tour; nothing
  issued and no contract time spent; speed, selection and drafts put back; `?` and Esc;
- the clock speeds and the contract strip;
- fast forward: 4,320 ticks (24 clock hours) in 5.0 s from pause, rising to a peak mid-way and
  landing at 1x; nine hours before the close, the red button and warning, and a run to the
  report card in 5 s;
- that retiming lowers congestion;
- map navigation with `<` `>` and the key map;
- the RENEWED and NOT RENEWED stamps, NEXT CONTRACT and retry;
- the contract picker;
- the crash scene: scheduled in the first hour, logged as a left-turn crash, two officers,
  police at 10 minutes, the tow truck at 30, and gone afterwards (with six screenshots);
- the measure previews (Contract 2): picking the realignment or the roundabout puts it on the
  map and leaves the live road alone, a measure that moves no pavement previews nothing, and
  CANCEL and CONFIRM end it;
- Contract 3: no DESIGN tab before it; the signals start on different cycles and are dialled
  into step; in the editor, with another intersection selected, one tap on the road between
  two intersections adds a lane to that stretch, on the side tapped, and selects the
  intersection it runs up to; each stretch's `-` and `+` work and are in view; drafts at two
  intersections are drawn together and ordered by CONFIRM ALL DRAFTS; a turn lane is dragged
  out of the stop line to 60 m and back to nothing, a left-turn phase is added and a
  movement toggled on the stage grid, a slip lane is added by a tap on its corner; each
  draft is priced and ordered; the work zones are half built at 12 hours and open as
  designed at 24; the contract is renewed at 78;
- the theme switch;
- every button at least 44 px, the editor's included.

It saves screenshots and a `result.txt` per size under `target/ui-smoke/`.

## Package for the desktop

```
mvn -Pdesktop package
target/dist/JerseyTraffic/bin/JerseyTraffic
```

This builds a jlink runtime and a jpackage app image (about 104 MB, no JDK needed to run it).
The image is for the operating system you build on. Verified on Linux x86_64 only.

## Android

Status: **built, and run on an emulator** (see the table below for exactly what was checked).

The Android build uses the free Gluon Substrate / GraalVM native-image path. Substrate's
current release only works with Gluon's GraalVM 22.1.0.1, which is Java 17, so the `android`
profile compiles the same sources as Java 17 against JavaFX 21. See DECISIONS.md item 3.

1. Download and unpack Gluon GraalVM 22.1.0.1 (Java 17, Linux):
   `graalvm-svm-java17-linux-gluon-22.1.0.1-Final.tar.gz` from
   <https://github.com/gluonhq/graal/releases/tag/gluon-22.1.0.1-Final>
2. Build:
   ```
   export GRAALVM_HOME=/path/to/graalvm-svm-java17-linux-gluon-22.1.0.1-Final
   mvn -Pandroid gluonfx:build gluonfx:package
   ```
   The first run downloads the Android SDK, NDK and JavaFX static libraries into
   `~/.gluon/substrate` (several GB). A build takes about a minute and a half after that.
3. The APK (arm64-v8a, debug-signed, about 31 MB) is written to
   `target-android/gluonfx/aarch64-android/gvm/Jersey Traffic.apk`.
4. Install it:
   ```
   adb install -r "target-android/gluonfx/aarch64-android/gvm/Jersey Traffic.apk"
   ```
   (`mvn -Pandroid gluonfx:install gluonfx:nativerun` should do the same with a device attached;
   that goal was not exercised here.)

The Android profile writes to `target-android/`, so it never disturbs the desktop build in
`target/`.

What does **not** work: the newer Gluon GraalVM (Java 23) fails immediately with
`Error: Could not find option 'ForceNoROSectionRelocations'`, because Substrate 0.0.69 passes a
flag that GraalVM no longer has.

## What was verified, and how

| Claim | Evidence |
|---|---|
| `mvn test` passes | 226 run, 0 failures, 1 skipped (the opt-in UI test), on JDK 25.0.3 |
| App launches into Contract 1; retiming changes congestion; RENEWED and NOT RENEWED stamps; next contract; retry; theme switch | UI smoke test, 151 of 151 checks at each of three window sizes, under Xvfb. |
| Contract 1's guided tour covers every tool and readout, costs nothing and puts the screen back | UI smoke test at each size walks all 28 stops from TAKE THE TOUR, checks each target is on screen and not under the card, and checks speed, selection and drafts afterwards; `docs/evidence/tour-favorability-phone.png`, `tour-cycle-length-desktop.png`. Not checked: reading the text on a real phone. |
| Speeds and frame rate | The UI smoke test measures 12 ticks in 2 s at 1x and 48 at 4x. While running the map repaints about 62 times a second (cars drawn between ticks); paused, 10. |
| Contract 1 is winnable and is lost on default timings | `SolverTest` (headless): default timings score 57-58, the known-good retiming 77-78, pass mark 65. The UI smoke test repeats the win through the real buttons (77, RENEWED) and loses a second week with old timings plus a risky roundabout (54, NOT RENEWED). |
| Contract 2 is renewed by a real fix and not by doing nothing | Headless, 8 seeds, pass mark 58, crash limit 7.0 a year: nothing scores 48-53 at 14.2 crashes a year; a roundabout 63-69 at 4.1; realignment plus the safety upgrade 58-64 at 6.2; the safety upgrade alone 52-59 at 11.4, and realignment alone 54-61 at 7.8, both not renewed on crashes. The UI smoke test orders the roundabout through the buttons and is renewed at 68. |
| Contract 2's demonstration crash plays out as described | `CrashSceneTest` and `SceneModelTest` (headless), and the UI smoke test's six scene screenshots at each size; `docs/evidence/desktop-contract-2-crash.png`, `desktop-contract-2-scene-police.png`, `desktop-contract-2-scene-tow.png`. In the default run: crash MON 06:47, police 06:57, tow truck in place 07:17, cleared 07:22; about 20 vehicles queued each way on Route 74 when it reopens. All 13 seeds tried staged a collision between two cars already on the road. Not checked: the scene after the player retimes the signal in the first hour, and real-time play by hand. |
| Contract 3 needs the signals in step and the road rebuilt | `ContractThreeTest` and `tools/Calibrate3` (headless, 8 seeds, pass mark 70): as built 34; signals in step only 39; the three rebuilds without retiming 57-58; in step plus Mill Lane's lanes 44-45; adding Ferry Rd's left-turn lanes 69-70 (on the line); adding the Depot Rd slip lane 77-78. The UI smoke test does all of it through the real buttons and the map and is renewed at 78 at each size; `docs/evidence/desktop-contract-3-out-of-step.png`, `desktop-contract-3-report.png`. |
| The road editor adds and removes lanes by taps, turn lanes by drags, slip lanes, heads and stages, only from Contract 3 | UI smoke test at each size (synthetic mouse events on the map canvas, and the panel's buttons); `DesignEditsTest` for every editing step. `docs/evidence/desktop-contract-3-editor-lanes.png`, `desktop-contract-3-editor-stretches.png` (a lane added between two intersections by one tap; drafts at two intersections), `desktop-contract-3-editor-stages.png`, `desktop-contract-3-editor-slip.png`, `phone-portrait-contract-3-editor-stages.png`. Contracts 1 and 2 have no DESIGN tab (checked on Contract 2). Not checked: a grip dragged by hand or by a finger. |
| A confirmed rebuild is a 24 hour work zone that is drawn going in | UI smoke test: three rebuilds ordered, half built at 12 clock hours, open as designed after 24; `docs/evidence/desktop-contract-3-construction.png` (work zone, 50% built), `desktop-contract-3-ferry-rebuilt.png` (left-turn lanes and doghouse heads), `desktop-contract-3-depot-rebuilt.png` (trucks on the slip lane). The staged drawing itself was looked at in screenshots, not asserted. |
| Picking a predefined project previews it on the map before it is confirmed | UI smoke test on Contract 2 at each size, and `DesignEditsTest` (the preview is a copy; the live road is untouched); `docs/evidence/desktop-contract-2-realignment-preview.png`, `desktop-contract-2-roundabout-preview.png`. The widening preview (Contract 1) is covered by the headless test only. |
| Realigning Contract 2's cross street curves it and keeps its ends | `RealignmentCurveTest`; visible in `docs/evidence/desktop-contract-2-realignment-preview.png`. Contract 2's balance is unchanged: the smoke test's roundabout run still scores 68 at 4.1 crashes a year. |
| `mvn javafx:run` with options | Started on Xvfb with `--skip-briefing --theme=dark --size=800x360` and captured in play |
| Desktop package runs | `mvn -Pdesktop package`, then the packaged launcher started on Xvfb and was captured on the briefing and in play |
| Android builds | `mvn -Pandroid gluonfx:build gluonfx:package` succeeded; APK inspected (arm64-v8a `libsubstrate.so`, package `com.micharski.jerseytraffic`, level, manifest, skin and font data present in the image) |
| Android runs | Installed on an Android 15 x86_64 emulator, which ran the arm64 binary through ARM translation. Briefing and Level 1 rendered; taps drove speed, steppers, four work orders, map selection and the theme switch; a swipe panned the map; no crash in about a minute. Rebuilt and rerun after the larger map, again after the driving rewrite and wider lanes (play screen rendered with traffic moving, `>` glided to the next intersection), and again after the to-scale roads (curbs, markings, jughandle STOP signs and traffic rendered on the play screen). Rebuilt and rerun after the contracts change: the briefing showed the contract picker, and Contract 2 rendered with the contract strip, the crash cell and the skewed Hollow Brook crossing. Rebuilt and rerun after the undivided road and the crash scene: Contract 2 played at 1x through the crash (the map closed in by itself; wrecks, flares, both officers and both police cars drawn, label reading POLICE DIRECTING TRAFFIC), then at 4x until 10:25 with the scene cleared and traffic normal; the game's process was still alive and logged no fatal exception. Captures in `docs/evidence/android-*.png` (`android-contract-2-skewed-crossing.png` predates the undivided road and still shows the median and jughandles). |

Not verified in this round: Android. The Java 17 compile guard (`mvn -Pandroid compile`) passes
with Contract 3 and the road editor, but the APK was not rebuilt or run after them.

Not verified: a physical Android device, a phone-sized Android screen (the emulator was a
tablet), pinch-zoom on a real touchscreen, rotation, backgrounding and resuming, a release-signed
APK, Windows and macOS packages. TODO.md lists these with the other known gaps.

## Layout

```
pom.xml
src/main/java/com/micharski/jerseytraffic/
  util/     Props (config loader), FixedStepClock
  sim/      flow model, signals, demand curves, congestion metric   (no JavaFX)
  game/     level, session, commands, favorability, risk, report    (no JavaFX)
  game/ext/ extension points: Procurement, Financing, Oversight
  viz/      map geometry and vehicle symbols                         (no JavaFX)
  theme/    palette and colour maths                                 (no JavaFX)
  assets/   sprite manifest                                          (no JavaFX)
  app/      JavaFX: screens, canvas renderer, theme, sprites
src/main/resources/com/micharski/jerseytraffic/
  config/   sim.properties, congestion.properties, favorability.properties, measures.properties,
            safety.properties
  levels/   contracts.properties, level1.properties, level2.properties, level3.properties
  skin/     palette.properties, skin.css
  assets/   manifest.csv, sprites/
  fonts/    Overpass Mono + OFL.txt
src/test/java/...   unit tests, SolverTest, UiSmoke, tools/Calibrate, tools/Calibrate3,
                    tools/GeneratePlaceholders
```

Tuning lives in the `.properties` files; no recompile is needed to change the congestion
formula and weights, favorability weights, measure costs and risks, the crash model, demand
curves, or a contract.
`tools/Calibrate` (test tree) prints favorability for a set of strategies across seeds; run it
after changing balance numbers (`tools/Calibrate3` for Contract 3).

## Other documents

- DECISIONS.md: choices made and why.
- TODO.md: known gaps.
- ASSETS.md: the sprite manifest and how to drop in final art.
