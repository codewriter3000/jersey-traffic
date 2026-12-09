# DECISIONS

Choices made while building the MVP, with the reason for each. Nothing here was expensive to
reverse, so none of it was held for sign-off; the two that deserve a second look are marked
**REVIEW**.

## Build and toolchain

1. **Maven, not Gradle.** One `pom.xml`, no wrapper scripts to keep in step, and the two plugins
   the project depends on (`javafx-maven-plugin`, `gluonfx-maven-plugin`) are first-class on
   Maven. Profiles carry the platform differences: default (desktop), `desktop` (packaging),
   `android`.

2. **Fresh code base.** The working tree was empty when work started; the old JavaFX 11 / Gradle
   prototype exists only in git history (it shows as deleted in `git status`; I did not delete
   it). It moved one scene-graph node per car along hand-built paths, which is the opposite of
   what the brief asks for (flow model, one canvas), so nothing was ported.

3. **REVIEW: Java 25 on desktop, Java 17 bytecode on Android, one source tree.** The only free
   route to an Android APK is Gluon Substrate, and its newest release (0.0.69, used by
   `gluonfx-maven-plugin` 1.0.29) passes a flag (`-H:+ForceNoROSectionRelocations`) that the
   newest Gluon GraalVM (Java 23) no longer accepts. The newest GraalVM that Substrate can drive
   for Android is Gluon GraalVM 22.1.0.1 (Java 17). So:
   - desktop builds with `--release 25` against JavaFX 25.0.1;
   - the `android` profile builds the same sources with `--release 17` against JavaFX 21.0.9
     (Gluon's Android JavaFX SDK is a 21 build).
   The cost: the code may only use Java 17 language features and APIs. `mvn -Pandroid compile`
   is the guard and was run after every slice. If "Java 25" must hold on Android too, the
   Android target has to wait for a Substrate release that supports a newer GraalVM; nothing in
   the code needs to change for that except deleting two properties in the profile.

4. **JPMS module for the app, class path for tests.** `module-info.java` keeps jlink/jpackage
   simple. Surefire runs with `useModulePath=false` so tests can reach package-private code
   without `opens` clauses.

5. **No runtime dependencies besides JavaFX.** Configuration is `.properties` and CSV read with
   the JDK. No YAML/JSON library means nothing to register for GraalVM reflection on Android.

6. **Desktop package is a jpackage app-image**, not an installer. It needs no extra system tools
   (deb/rpm/WiX) and runs from any folder. Installer types are a one-word change to the
   `--type` argument in the `desktop` profile.

6a. **The Android profile builds into `target-android/`.** Its Java 17 class files never mix
    with the desktop build in `target/`, so switching between the two needs no `clean`.

6b. **`mvn -Pdesktop package` deletes `target/dist` first.** jpackage refuses to overwrite an
    existing app image, which made the second package run fail.

## Architecture

7. **Layers, enforced by a test.** `util` -> `sim` -> `game` -> `viz` are plain Java;
   `theme` and `assets` are plain Java with no game imports; only `app` touches JavaFX.
   `LayeringTest` reads the compiled classes and fails the build if `sim`, `game`, `viz`,
   `theme`, `assets` or `util` reference JavaFX or AWT, if `sim` references `game`, or if
   `theme`/`assets` reference `sim` or `game`.

8. **All game changes are `GameCommand` values** (`Retime`, `Build`, `RemoveCameras`), applied by
   `GameSession.apply` and logged with their tick. The UI, the solver test and the UI smoke run
   all go through the same door. A recorded command list replays a session exactly, which is
   also the hook a future multiplayer mode would use.

9. **Extension points, not features**, for the out-of-scope systems: `game.ext.Procurement`
   (contract price), `Financing` (can this be funded), `Oversight` (sees every revision). The
   MVP wires list price, cash only, and no oversight (`Extensions.mvp()`). Bidding, bonds,
   corruption and reprimands were not built.

## Simulation

10. **Flow model.** One tick is one second of traffic time. Each approach is a link with a
    free-flow transit buffer and a stop-line queue holding fractional vehicles. Internal links
    have finite storage, so queues spill back and block the upstream signal. There are no
    individual cars and no pathfinding.

11. **Two-phase signals with jughandles.** New Jersey state highways ban left turns from the
    mainline; left-turning traffic leaves by a jughandle before the stop line and joins the
    cross-street queue. That is authentic and it lets every signal be a simple two-phase
    (main / cross) controller, so the three retiming knobs in the brief are the whole control
    surface: cycle length, main-street split, offset.

12. **Roundabouts use gap acceptance**: entry capacity per lane falls exponentially with
    circulating flow. A roundabout has nothing to time; it trades peak capacity on the main
    road for the absence of red time.

13. **Compressed day.** One clock hour is 180 ticks; 1x plays 12 ticks per real second. Level 1
    runs Monday 05:00 to Friday 21:00: 28 minutes at 1x, 14 at 2x, 7 at 4x. Signal cycles are
    still real seconds, so a 60 s cycle takes 5 real seconds at 1x and is watchable.

14. **A baseline day runs before play starts.** The corridor is simulated for 24 clock hours on
    its default timings before the first frame, so the readouts and favorability start from
    real numbers and the report card has a true "before".

15. **Demand** is four curves (AM rush, midday, PM rush, overnight) times per-stream volumes,
    times a seeded AR(1) noise factor, times the induced-demand multiplier. All randomness comes
    from a SplitMix64 generator with named streams, and the model uses `StrictMath`, so a seed
    reproduces a run bit for bit on any machine (`SolverTest.headlessRunsAreDeterministic`).

16. **Induced demand is partial and capacity-based.** Each direction's demand multiplier drifts
    (10 clock-hour lag) toward `1 + 0.30 * (bottleneck capacity / original - 1)`, clamped to
    0.90 .. 1.35. Raising the bottleneck by widening pulls in more traffic, which loads the
    neighbouring signals. Road widening is offered as a measure precisely so the player can try
    "just widen the road" and watch it disappoint (`SolverTest` and `FlowModelTest` cover both).

17. **Congestion index lives in one file as a formula.** `config/congestion.properties` holds
    the expression and its weights and reference values; a 150-line expression evaluator runs
    it. Tuning the metric, or changing its shape, never needs a recompile.

18. **Green-wave hit rate** counts vehicles on internal links that reach the stop line and can
    leave within a few seconds (4 s of queue tolerance), as a share of all arrivals.

## Game rules

19. **Favorability** is a weighted composite of four 0..100 scores (congestion 60 %, spending
    10 %, district fit 20 %, ticketing 10 %) that public opinion drifts toward with a 9
    clock-hour lag. Ticket revenue is optional: `tickets.enabled` in
    `config/favorability.properties`.

20. **The stamp can never contradict the number.** `WinCheck` compares the rounded score that is
    printed on the report card with the pass mark, not the hidden decimal.

21. **Demographics never lock a measure; they make it risky.** Each measure has an affinity
    (weighted income, homeownership, car ownership) per district. Above the threshold it is
    AVAILABLE and earns district-fit points; below, it is AVAILABLE BUT RISKY: it costs fit
    points and rolls for a cost overrun and for organized pushback, with odds that grow the
    further below the threshold the district sits. The odds are shown before the player confirms.
    Rolls come from a stream named by measure, intersection and order count, so the outcome does
    not depend on what else the player did first.

22. **Measures in Level 1:** signal retiming, roundabout conversion, road widening, red-light
    cameras. Bike lanes have a rule in `measures.properties` but are not offered: the flow model
    has no bicycles, so they would be a favorability button with no traffic effect.

23. **Retiming is a work order that costs $4,000.** Editing a draft plan is free; putting it in
    the field costs money and adds a line to the revision table. This keeps "spend" meaningful
    in a level whose main tool is free in real life, and discourages blind fiddling.

24. **Retry uses the next seed** (level seed + attempt number). The level is the same; the
    demand noise and risk rolls are not, so a retry is not a replay.

25. **Balance targets** (pass mark 65), checked across seeds with `tools/Calibrate` after the
    map was lengthened (item 26): default timings 57-58 (fail); known-good retiming 77-78 (pass);
    good splits alone 71 (pass); roundabout alone at CR 613 54-60 (fail); widening alone 54-55
    (fail); retiming plus a Commons roundabout 76-77; retiming plus a CR 613 roundabout 67-72.
    The known-good plan (70 s cycle, offsets alternating 0 / 35 s) is in
    `src/test/java/.../game/Solutions.java`.

## Presentation

26. **Lengths to scale; widths exaggerated.** Every road is drawn at 1.5 world units per
    metre, so a link's drawn length matches its modelled length and a queue's drawn length
    matches its vehicles. Lanes (24 units, 16 m) and vehicle symbols (24 units long, 12 wide)
    are drawn larger than life so they read on a phone, with a car filling half its lane as on a
    real road; the title block says LENGTHS TO SCALE. Level 1's
    segments were lengthened from 560/480/640 m to 850/720/960 m after play-testing showed the
    intersections crowded together; travel times are now 43/36/48 s, which is why the
    known-good cycle went from 50 s to 70 s.

27. **Vehicles on screen are a visualization with identity.** Each symbol stands for 3
    modelled vehicles and lives from the edge of the map to the edge of the map; symbols are
    removed only there (`VisualizationTest.symbolsOnlyDisappearAtTheEdgeOfTheMap`). The
    visualizer is headless and never feeds back into the model.

27b. **Cars drive; the model sets the totals.** Each car is given its movement (through, right,
     left, or jughandle) when it appears, in exactly the model's proportions for that approach
     (`FlowSimulation.movementShare`), so it can get into the right lane and slow down before it
     turns. Cars accelerate at 2 m/s² and brake at 3 m/s², follow the car ahead, change lanes when
     there is a gap, and brake to about 16 km/h for a right turn. The model's discharge count is
     the permit to cross a stop line; a car may run at most one symbol per lane ahead of it on a
     green, so the picture cannot drift from the numbers. Right of way: no entering on red; no
     entering while crossing traffic is still in the box or the road beyond is full (don't block
     the box); a left-turner pulls to just past the middle of the intersection and waits there
     until oncoming traffic has a 6 s gap or its light changes, and the cars behind it wait at the
     line; opposing left-turners turn in front of each other; at a roundabout, cars slow to
     yield speed, enter only when the circle is clear, and drive round the island
     counter-clockwise. State-route left-turners at a signal still use the jughandle (item 11):
     that is how the model routes them, so they never turn left across the median at a signal.
     An earlier version picked each car's direction at the stop line from what any approach owed
     a destination, so cars made turns the model never sent them on.

27a. **Opening view, glide and key map.** At this scale the corridor is several screens long, too
     long to read at once. The map opens on the worst intersection, framed to show its
     cross street; `<` and `>` glide to the neighbouring intersection; a key map (the whole
     corridor in miniature, visible part boxed) can be tapped or dragged to move. The camera never
     pans past the ends of the sheet and keeps the map clear of the key map, zoom buttons, title
     block and legend; labels that would fall under those overlays slide into the clear band on a
     paper patch.

28. **Two fixed-step clocks.** The simulation clock steps 12 x speed times per second. The
    flipbook clock steps 10 times per second and drives sprite frames, pencil "boil" and map
    repaints. The map is deliberately repainted at the flipbook rate (and immediately on pan,
    zoom or tap): it gives the hand-animated look and keeps a phone cool.

29. **One palette file feeds both themes.** `skin/palette.properties` defines the light theme by
    role. The dark theme is the same colours with HSL lightness inverted, plus optional
    `<role>.dark` overrides. `skin.css` contains no colour literals, only `-jt-*` names that
    `Theme` sets on the scene root; `PaletteTest` enforces that and checks contrast. That test
    caught the original amber pencil colour at 2.9:1 on cream paper; it is now 4.0:1.

30. **Steppers instead of sliders** for cycle, split and offset: exact values with a thumb,
    press-and-hold to repeat, 44 px buttons. The inspector also draws a time-space diagram of
    the draft plans, the tool a signal engineer would actually use to set offsets.

31. **Responsive layout.** Landscape puts the inspector beside the map; portrait puts it under
    the map and wraps the top bar to two rows.

31a. **Fixed safe-area allowance on phones.** The first emulator run showed Android's status
     bar and gesture bar drawn over the app's top and bottom rows. JavaFX on Android does not
     report insets, so the root is padded by 28 px (top) and 24 px (bottom) on mobile,
     adjustable with `--insets`. Reading the real insets is in TODO.md.

32. **Placeholder art is generated** by `tools/GeneratePlaceholders` (test tree) and named
    `placeholder_*.png`. See ASSETS.md.

## Testing

33. **The UI smoke test is opt-in** (`-Dui.smoke=true`) because it opens real windows. It runs
    the real application in a child JVM at desktop, phone-landscape and phone-portrait sizes,
    presses the real buttons, asserts on the game state, and saves screenshots. It writes PNGs
    with a 40-line encoder so the test needs neither AWT nor `javafx.swing`.

33a. **A few screenshots are kept in `docs/evidence/`** (about 2 MB): desktop, phone-size and
     Android-emulator captures from the verification runs, so the README's claims can be checked
     without rebuilding. Delete the folder if you would rather not carry them.

34. **REVIEW: nothing was committed.** The brief did not ask for commits, so the work is in the
    working tree only. `.gitignore` was added for `target/` and IDE files.
