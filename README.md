# Jersey Traffic

A single-player traffic-engineering puzzle game. You are the Chief Highway Engineer of a
fictional state DOT. Level 1 is Route 61: four congested signalized intersections through the
Borough of Marlow and Gifflin Township. Retime the signals (cycle length, main-street split,
offset), convert an intersection to a roundabout if you must, and keep the public on your side
until the contract closes on Friday night. The report card is stamped PASS or FAIL.

This is the MVP: Level 1 only, placeholder art.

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
| `--skip-briefing` | Open straight into Level 1 |
| `--insets=TOP,BOTTOM` | Padding kept clear for phone system bars (default `28,24` on Android, none on desktop) |

## Playing

- **Top bar:** pause (`II`), `1x` / `2x` / `4x`, the clock, congestion index, favorability
  against the pass mark, funds, and the light/dark switch.
- **Map:** tap an intersection to select it. Drag to pan; mouse wheel, pinch, or the `-` `+`
  `FIT` buttons to zoom. `<` and `>` in the inspector select and glide to the neighbouring
  intersection; tap or drag the key map (top left) to jump along the corridor. The letter on
  each intersection is its level of service (A to F); a red line along an approach is its
  queue. Each car symbol is 3 vehicles and stays on screen from the edge of the map, through
  queues and intersections, to the edge of the map. Cars slow down for turns, change lanes,
  wait in the middle of the intersection to turn left until oncoming traffic clears, and yield
  at roundabouts; state-route left-turners use the jughandle ramps. Road lengths are to scale (the corridor is
  about 2.5 km between the first and last signal); lane widths and cars are exaggerated.
- **TIMING tab:** steppers edit a *draft* plan (press and hold to repeat). The time-space
  diagram shows all drafts: bars are main-street green, slanted lines are platoons. Nothing
  changes on the street until you press ISSUE WORK ORDER ($4,000 per signal).
- **MEASURES tab:** the district's demographics and the measures on offer, each marked
  AVAILABLE or AVAILABLE BUT RISKY. Ordering one shows the price, the work-zone time and the
  odds of a cost overrun or organized pushback before you confirm.
- **LOG tab:** the revision table of everything you ordered and what came of it.
- **Keyboard (desktop):** `Space` or `P` pause, `1` `2` `4` speed, `T` theme.

A full week is 28 minutes at 1x, 14 at 2x. RETRY on the report card starts again immediately.

## Test

```
mvn test
```

134 tests: flow model, signal timing, congestion metric, win check, demographic risk,
favorability, the level file, the asset manifest, the palette and skin, layering rules, the
vehicle visualizer (symbols only vanish at the map edge and track the model's counts; cars never
collide at signals, brake before turns, wait mid-intersection to turn left, and circle the
roundabout island), and the scripted solver (`SolverTest`: the default timings lose, a known-good retiming wins, and seeded
headless runs are bit-for-bit repeatable). One test is skipped by default: the UI smoke test,
because it opens windows.

### UI smoke test (opens windows)

```
xvfb-run -a mvn test -Dui.smoke=true -Dtest=UiSmokeTest     # headless Linux
mvn test -Dui.smoke=true -Dtest=UiSmokeTest                 # machine with a display
```

It launches the real app at 1120x700, 800x360 and 390x844, presses the real buttons through a
whole winning week and a whole losing week, checks 40 things per size (clock speeds, retiming
lowers congestion, map navigation with `<` `>` and the key map, PASS and FAIL stamps, retry,
theme switch, every button at least 44 px), and
saves screenshots and a `result.txt` per size under `target/ui-smoke/`.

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
| `mvn test` passes | 134 run, 0 failures, 1 skipped (the opt-in UI test), on JDK 25.0.3 |
| App launches into Level 1; retiming changes congestion; PASS and FAIL stamps; retry; theme switch | UI smoke test, 40 of 40 checks at each of three window sizes, under Xvfb. Congestion index at 08:30 fell from 42.5 to 19.5 after retiming through the UI. |
| Level 1 is winnable and is lost on default timings | `SolverTest` (headless): default timings score 57-58, the known-good retiming 77-78, pass mark 65. The UI smoke test repeats the win through the real buttons (77, PASS) and loses a second week with old timings plus a risky roundabout (54, FAIL). |
| `mvn javafx:run` with options | Started on Xvfb with `--skip-briefing --theme=dark --size=800x360` and captured in play |
| Desktop package runs | `mvn -Pdesktop package`, then the packaged launcher started on Xvfb and was captured on the briefing and in play |
| Android builds | `mvn -Pandroid gluonfx:build gluonfx:package` succeeded; APK inspected (arm64-v8a `libsubstrate.so`, package `com.micharski.jerseytraffic`, level, manifest, skin and font data present in the image) |
| Android runs | Installed on an Android 15 x86_64 emulator, which ran the arm64 binary through ARM translation. Briefing and Level 1 rendered; taps drove speed, steppers, four work orders, map selection and the theme switch; a swipe panned the map; no crash in about a minute. Rebuilt and rerun after the larger map, and again after the driving rewrite and wider lanes: play screen rendered with traffic moving, and `>` glided to the next intersection. Captures in `docs/evidence/android-emulator-*.png`. |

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
  config/   sim.properties, congestion.properties, favorability.properties, measures.properties
  levels/   level1.properties
  skin/     palette.properties, skin.css
  assets/   manifest.csv, sprites/
  fonts/    Overpass Mono + OFL.txt
src/test/java/...   unit tests, SolverTest, UiSmoke, tools/Calibrate, tools/GeneratePlaceholders
```

Tuning lives in the `.properties` files; no recompile is needed to change the congestion
formula and weights, favorability weights, measure costs and risks, demand curves, or the level.
`tools/Calibrate` (test tree) prints favorability for a set of strategies across seeds; run it
after changing balance numbers.

## Other documents

- DECISIONS.md: choices made and why.
- TODO.md: known gaps.
- ASSETS.md: the sprite manifest and how to drop in final art.
