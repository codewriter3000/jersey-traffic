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

13. **Compressed day.** One clock hour is 180 ticks. A contract runs Monday 05:00 to Friday 21:00
    (Contract 2 from 06:00, item 43).
    Signal cycles are still real seconds.

    **Revised on request:** 1x now plays 6 ticks per real second, half the old rate, so the old
    1x is the new 2x. A contract therefore takes:

    | Speed | Ticks per real second | Contract length | 60 s signal cycle |
    |---|---|---|---|
    | 1x | 6 | 56 min | 10 s |
    | 2x | 12 | 28 min | 5 s |
    | 4x | 24 | 14 min | |
    | 8x | 48 | 7 min | |

    An `8x` button (key `8`) was added so the old fastest speed is still there. The brief's
    "20-30 minutes" now holds at 2x, and `LevelTest` checks it there. **Revised again:** the 8x
    button is gone, replaced by fast forward (item 47).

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

20. **The stamp can never contradict the number.** The stamps now read RENEWED and NOT RENEWED
    (item 35). `WinCheck` compares the rounded score that is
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

26. **Everything to one scale, to FHWA / AASHTO / MUTCD dimensions.** Every road is drawn at 1.5
    world units per metre, widths as well as lengths, so a queue's drawn length matches its
    vehicles and a car fits its lane as on a real road. Cross section of the state route: 12 ft
    lanes, an 8 ft outside shoulder, and a 2 ft Jersey barrier with 2 ft shy distance each side.
    Cross streets: 12 ft lanes and a 2 ft curb and gutter, 25 ft corner returns, stop bars 14 ft
    back (a 10 ft crosswalk plus 4 ft). Jughandle ramps: one 16 ft turning lane between curbs.
    Markings: 6 in lines, 24 in stop bars, 10 ft stripes with 30 ft gaps, solid for the last
    100 ft before a stop bar, dotted across the mouth of a ramp, continental crosswalks, yield
    lines (shark's teeth) at roundabout entries. Vehicles are the AASHTO design vehicles P
    (19 x 7 ft) and SU-30 (30 x 8 ft). The title block says DRAWN TO SCALE. Only symbols that
    would be invisible at true size are enlarged: STOP signs, signal heads and the
    level-of-service letter, plus a 3 px floor on a car's length when zoomed far out. Level 1's
    segments are 850/720/960 m (travel times 43/36/48 s, known-good cycle 70 s). The map opens
    about 400 m across, on one intersection and its jughandles, and zooms in to 10 px per world
    unit (about 15 px per metre).

26a. **The roadway is drawn by `RoadRenderer` from a cached plan.** Pavement, shoulders, curbs,
     barrier, islands, markings and signs are worked out once per layout, in world units, as a
     list of polygons and polylines. The list is rebuilt only when a lane is added or an
     intersection becomes a roundabout, and each frame draws it under the camera transform,
     culled to the view. Curbs are clipped wherever two roadways meet, so a jughandle or a cross
     street really joins the road it meets. Below 0.5 px per world unit the fine markings,
     crosswalks, arrows and STOP signs are left out. The palette gained `shoulder`, `concrete`,
     `grass`, `marking_white` and `marking_yellow`; paint keeps light `.dark` values so the
     lines still read in the dark theme.

26b. **Cross streets widen at a signal for a left-turn lane.** 140 ft of storage and an 80 ft
     taper. Through lanes shift out a lane, and a yellow-hatched painted median opposite keeps the
     through lanes in line across the intersection. Left-turners use lane 0 and wait there at
     the stop bar, so through traffic is no longer stuck behind them. At a roundabout the same
     widening holds a raised splitter island instead.

27. **Vehicles on screen are a visualization with identity, one per vehicle.** Every modelled
    vehicle is drawn (it was one symbol per 3) and lives from the edge of the map to the edge
    of the map; symbols are removed only there
    (`VisualizationTest.symbolsOnlyDisappearAtTheEdgeOfTheMap`). The visualizer is headless
    and never feeds back into the model.

27b. **Cars drive; the model sets the totals.** Each car is given its movement (through, right,
     left, or jughandle) when it appears, in exactly the model's proportions for that approach
     (`FlowSimulation.movementShare`), so it can get into the right lane and slow down before it
     turns. Cars accelerate at 2 m/s² and brake at 3 m/s², follow the car ahead, change lanes when
     there is a gap, and brake to about 16 km/h for a right turn. The model's discharge count is
     the permit to cross a stop line; cars may run only a few vehicles per lane ahead of it
     (item 27c), so the picture cannot drift from the numbers. Right of way: no entering on red; no
     entering while crossing traffic is still in the box or the road beyond is full (don't block
     the box); a left-turner pulls to just past the middle of the intersection and waits there
     until oncoming traffic has a 6 s gap or its light changes, and the cars behind it wait at the
     line; opposing left-turners turn in front of each other; at a roundabout, cars slow to
     yield speed, enter only when the circle is clear, and drive round the island
     counter-clockwise. State-route left-turners at a signal still use the jughandle (item 11):
     that is how the model routes them, so they never turn left across the median at a signal.
     An earlier version picked each car's direction at the stop line from what any approach owed
     a destination, so cars made turns the model never sent them on.

27c. **Car following is Gipps-style, with a one-second reaction.** A driver picks the fastest
     speed from which they could still stop behind where the car ahead was a second ago, plus a
     0.3 s margin. When a light turns green the queue moves off as a start-up wave, each car a
     moment after the one ahead, and no car runs up to the car in front and stops again (the
     "snake"). `VisualizationTest.queuesDischargeSmoothlyAtAGreen` holds stops on green below
     5 % of departures; the sweep measures about 0.3 %. A car may run at most 3 vehicles per lane
     ahead of the model's discharge count; the cap that stops it running ahead of the waiting
     cars applies only to links fed from the map edge, so permits are never thrown away inside
     the corridor.

27d. **A jughandle ends at a T junction with a STOP sign.** The ramp leaves the outer lane, swings
     away and meets the cross street square, with curb returns. A ramp car stops at the stop bar
     with its front bumper at the bar, then needs a 5 s gap in the lanes it crosses (traffic
     leaving the intersection) and 4 s in the lane it joins. It then turns left into the inside
     through lane and goes on across the state route. A car still turning counts as already in
     that lane: cars behind it follow it, and it follows the cars ahead. Queued cross-street
     traffic leaves the junction clear for a car that has waited, and kerb-lane traffic on the
     state route follows ramp cars along the stretch they share.

27e. **Roundabouts on a two-lane route have two circulating lanes.** The inscribed circle is
     55 m (42 m with one 18 ft lane on a one-lane route), with two 16 ft lanes. Lane use follows
     the markings: left turns, and through traffic from the inside entry lane, circulate on the
     inside; right turns and other through traffic on the outside. Entries and exits are
     tangential curves. Entering cars accept a 4.5 s gap in their circulating lane, 3.2 s after
     waiting 6 s and 2.3 s after 15 s, and still give way at the circle's edge if a car
     arrives within 2 s. Cars on the circle follow each other by arc distance. An earlier
     one-lane circle could not carry two arterial lanes and locked up.

27a. **Opening view, glide and key map.** At this scale the corridor is several screens long, too
     long to read at once. The map opens on the worst intersection, framed to show its
     cross street; `<` and `>` glide to the neighbouring intersection; a key map (the whole
     corridor in miniature, visible part boxed) can be tapped or dragged to move. The camera never
     pans past the ends of the sheet and keeps the map clear of the key map, zoom buttons, title
     block and legend; labels that would fall under those overlays slide into the clear band on a
     paper patch.

28. **Two fixed-step clocks.** The simulation clock steps 6 x speed times per second (item 13).
    The flipbook clock steps 10 times per second and drives sprite frames, pencil "boil", the
    HUD, the inspector and the time-space diagram.
    - **Revised:** the map was first repainted at the flipbook rate only, for the hand-animated
      look and to keep a phone cool. Cars then moved in jumps: a tick is a whole second of
      traffic, so at 1x a car jumped 6 times a second and at 8x the screen showed 10 of 48
      ticks. On request, while the game runs the map now repaints at the display rate (about
      60 fps). Cars are drawn between the last two ticks (`VehicleVisualizer.symbols(alpha)`,
      with `alpha` the sim clock's fraction into the next tick), so they glide.
    - **Kept at 10 fps:** the sprite wobble and the pencil boil, so the drawing still looks
      hand-animated, and the HUD and panel, which change slowly.
    - **Paused:** back to 10 repaints a second.
    - **Cost:** cars are drawn up to one tick behind the model (1/6 s at 1x), which nobody can
      see. A car that moves more than 80 m in a tick (a jump, not driving) is drawn where it is
      now, without gliding.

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

33a. **A few screenshots are kept in `docs/evidence/`** (about 4 MB): desktop, phone-size and
     Android-emulator captures from the verification runs, so the README's claims can be checked
     without rebuilding. Delete the folder if you would rather not carry them.

34. **REVIEW: nothing was committed.** The brief did not ask for commits, so the work is in the
    working tree only. `.gitignore` was added for `target/` and IDE files.

## Contracts, renewal and safety

35. **Pass/fail became contract renewal.** Each level is a contract with renewal terms, checked
    when it closes (`game/Renewal`).
    - Every contract has the favorability term. A contract can add a predicted-crash limit at
      one intersection.
    - Renewed means every term is met. `ReportCard.verdict` is PASS exactly when renewed, so
      Contract 1's outcome is unchanged.
    - The report card lists each term as MET or NOT MET, and the revision table ends with
      `CONTRACT CLOSED: RENEWED` or `NOT RENEWED (reason)`.
    - The same check runs live for the top bar's outlook.
    - A renewed contract offers NEXT CONTRACT; the last one offers REPLAY.
    - Crash figures are compared as printed (one decimal), like favorability (item 20).

36. **The contract strip** sits under the readouts and spans the full width, so it fits a phone
    too. It shows:
    - when the contract closes;
    - a Monday-to-Friday schedule bar, with ticks at midnight and a marker for now;
    - the time left (amber in the last 12 hours);
    - the renewal outlook, naming the first unmet term.

    The clock cell lost its unlabelled progress bar, which nobody could read as "time to close",
    and shows the day period instead. The top bar grew by 22 px.

37. **Contracts are listed in `levels/contracts.properties`; both can be picked on the
    briefing.** Renewing Contract 1 leads to Contract 2. Contract 2 is not locked behind
    Contract 1: nothing is saved between launches (TODO.md), so a lock would mean replaying an
    hour of Contract 1 every time. Adding a lock later needs only saved progress.

38. **Contract 2 is about safety.** Route 74 at Hollow Brook Rd: a county road on an old farm
    lane crosses at 50 degrees, 40 degrees off square.
    - **Skew limit:** AASHTO wants at least 60 degrees and prefers 75 or more, so 50 is a
      classic high-crash skew.
    - **Renewal terms:** favorability 58, and predicted crashes there of 7.0 a year or fewer
      (about half the starting 14.2, which matches "41 crashes in three years").
    - **Measures:** retiming, roundabout, red-light cameras, and two new ones from the FHWA
      Proven Safety Countermeasures:
      - REALIGNMENT: $1.10M, 24 h; removes the skew. Supported in Hollow Brook.
      - SIGNAL SAFETY UPGRADE: $120K, 4 h; backplates, ITE yellow and all-red, high-visibility
        crosswalks, warning signs. Never risky.
    - **Districts:** the roundabout is mildly risky in Hollow Brook Township ("long-time
      residents distrust roundabouts").
    - **Favorability weights** are the level's own: congestion 30 %, spending 10 %, district
      fit 15 %, tickets 5 %, safety 40 %.
    - **Balance**, headless over 8 seeds:

      | Strategy | Favorability | Crashes a year | Renewed |
      |---|---|---|---|
      | Doing nothing | 48-53 | 14.2 | No |
      | Roundabout | 63-69 | 4.1 | Yes |
      | Realignment plus safety upgrade | 58-64 | 6.2 | Yes, narrowly: the expensive path |
      | Safety upgrade alone | 52-59 | 11.4 | No, on crashes |
      | Realignment alone | 54-61 | 7.8 | No, on crashes |

    `ContractTwoTest` holds these outcomes.

39. **The crash model** (`game/Safety`, `config/safety.properties`). Predicted crashes a year use
    the Highway Safety Manual method:
    - The HSM urban/suburban four-leg signalized SPF for multiple-vehicle crashes,
      `exp(-10.99 + 1.07 ln AADTmaj + 0.23 ln AADTmin)`. AADT comes from the level's demand
      curves.
    - Crash modification factors:
      - skew: `exp(0.015 x skew degrees)`, 1.82 at 40 degrees;
      - signal to roundabout: 0.52 (FHWA);
      - safety upgrade: 0.80;
      - red-light cameras: 0.90 (fewer angle crashes, more rear-end).

    Crash events need dramatizing. At real rates an intersection with 14 crashes a year would
    show none in a week, so events happen 20 times as often as predicted (about 7 a contract on
    the corridor when nothing is done). The renewal term uses the prediction, not the event
    count, so luck cannot decide renewal.
    - **Effect on traffic:** each crash cuts the intersection's discharge to 70 % for 24-60
      minutes, 30 more with injuries.
    - **Rolls:** each intersection draws one number per tick from its own seeded stream
      whatever happens, so the player's choices change the odds but never shift the dice.
    - **Crash types:** the share of right-angle crashes rises with skew.
    - **Safety score:** the public judges improvement against the crash record it knows.
      The score is `15 + 130 x (1 - predicted now / predicted at start)`, less 7 points per crash
      and 5 per injury crash in the last 24 clock hours.
    - **Contract 1 is untouched:** it does not switch the model on (`safety.enabled`), so its
      balance and tests are unchanged.

    A bug found by `ContractTwoTest`: the lane never reopened after a crash. It was fixed before
    balancing.

40. **The skewed crossing is drawn by warping a square layout** (`MapGeometry.warp`).
    - **Why:** cars, queues, turns and right-of-way all work on the square layout, which the
      collision sweeps already cover. Only drawn positions and headings are warped.
      Re-deriving the cross street's geometry at an angle would have touched every turning path
      in the visualizer.
    - **How:** round the skewed intersection the drawing is sheared so the cross street leans
      40 degrees. Along the route it is stretched by 1/cos 40 = 1.31, so the leaning street keeps
      its true 12 ft lanes measured square to the lane. Lines along the route stay straight.
    - **Fade-out:** the lean fades out from 75 to 360 world units (50-240 m) from the centre.
      Beyond that the drawing only shifts along the route, by about 66 units each side.
    - **What follows:** stop bars and crosswalks lie parallel to the other road, as they often
      do at real skewed crossings. One pair of corners is sharp, the other wide. (Where a
      skewed crossing has jughandles, their T junctions meet the leaning street at the same
      angle; Contract 2 no longer has any, item 41.)
    - **Cost:** distances along the leaning legs are stretched by 1.31, so cars there look 31 %
      further apart and faster than they are. Dash lengths keep their true 10 ft.
    - **Roundabout:** building a roundabout at a skewed crossing realigns its approaches, so the
      skew goes to 0 when it opens.
    - **Tests:** `SkewTest` checks the angle, the lane width, the far-field shift, that the
      drawing never folds, headings, and no collisions. A 12-run sweep found one overlapping
      pair-tick (a lane change on the north leg).

41. **Contract 2's state route is undivided and has no jughandles** (asked for). Route 74 is
    now an older four-lane road: a double yellow centre line instead of a barrier, and left
    turns made at the signal from the inside lane, across oncoming traffic. Two switches in
    the level file, `route.divided` and `route.jughandles`, both false; Contract 1 keeps the
    New Jersey standard (item 11).
    - **Flow model:** the share that used to leave by the jughandle (`share.jughandle`) now
      turns left at the stop line and leaves north or south directly. Left-turners wait in the
      inside through lane for a gap and hold up the cars behind, so a state-route approach's
      capacity is divided by `1 + leftShare x (E - 1)`, with `E = 4` through cars per permitted
      left turn (HCM, moderate opposing flow; `signal.permittedLeftEquivalent`). At Hollow
      Brook's 5 % that costs 13 %.
    - **Picture:** a state-route left-turner pulls past the middle of the intersection, waits
      there square in its lane, and turns through a gap in the oncoming inside and outside
      lanes. Cars stuck behind it on green move to the outside lane if there is room. Cross
      street left-turners have no median to wait beside any more, so the two opposite ones
      stop nose to nose short of the centre and turn in front of each other, one at a time.
      A left-turner gives way to an oncoming right-turner heading for the same lane.
    - **Balance:** re-probed over 8 seeds after this, the demonstration crash and the 06:00
      start; item 38's table has the new figures. Every outcome is as before and the scores
      moved by a point at most.
    - **Not changed:** the crash model. The HSM four-leg signal SPF does not distinguish
      permitted lefts from jughandles, so predicted crashes are as before.

42. **A demonstration crash in Contract 2's first hour** (asked for): a driver turning left off
    the state route at Hollow Brook Rd is hit by an oncoming car; police come after 10 clock
    minutes and direct traffic round the wrecks; a tow truck comes at 30 minutes and takes both
    cars away. `incident.site` and `incident.withinMinutes` in the level file; timing in
    `config/sim.properties` (`scene.*`).
    - **Who owns what.** The flow model owns the timetable and the capacity (`sim/Scene`,
      `FlowSimulation.scheduleScene`); the picture stages it (`VehicleVisualizer.Incident`,
      `SceneLayout`); the session logs it. The picture still never feeds back into the model
      (item 27), so the model fixes the timetable 32 traffic seconds ahead
      (`scene.noticeSeconds`) to give the picture time to get a left-turner into the middle.
      Until then the timetable is a forecast that follows the signal, so retiming moves it.
    - **Timetable** (traffic seconds; 3 to the clock minute). The crash is 12 s into the last
      main-street green that starts within 58 clock minutes of the start (in the default run
      MON 06:47). Police +30 s (06:57). Officers stop everyone 8 s before the tow truck is in
      place at +90 s (07:17). It loads for 4 clock minutes, and the intersection reopens 4 s
      after it leaves (07:22).
    - **What gets past, in the model.** From the crash until the hold, the state route
      discharges at 15 % of its two-lane saturation flow in each direction (`scene.passFactor`:
      both lanes take turns through the outside lane at walking pace, about one car every
      7 s, which is what the picture manages) and the cross street at 80 % of its one lane.
      Left turns are banned at the scene; those drivers go straight on. Until police arrive
      the signal still runs. Then officers run their own 50 s cycle, 60 % to the state route,
      and the signal heads flash red. During the hold nothing moves.
    - **The backup.** At 06:47 demand is close to that reduced capacity and rising, so queues
      build slowly under the officers and fast during the hold: about 20 vehicles each way on
      the state route when it reopens, some 45 stopped cars on screen. It drains over the
      next few signal cycles.
    - **Staging the crash in the picture.** The eastbound car at the front of the inside lane
      is made the left-turner and held at its waiting point. When a westbound car in the
      inside lane is two or three seconds away at speed, the left-turner pulls out and the two
      meet, then slide to rest across both inside lanes. Two fallbacks keep the picture in
      step with the model whatever the traffic: if no westbound car is coming, one is put on
      the road eight seconds upstream; if the green runs out first, the wrecks are simply put
      in place. `CrashSceneTest` runs 7 seeds; the shipped seed gets the staged collision.
    - **Everyone else.** State-route traffic moves to the outside lane and passes one car at a
      time each way; cars in the side street's left-turn lanes go straight on instead;
      side-street traffic pulls 3 ft towards the curb to let the police cars and the tow truck
      come down the middle. The police cars park in the side street's left-turn lanes, an
      officer stands on each side of the wrecks facing whichever traffic they are dealing
      with, and flares ring the wrecks. The tow truck waits at the edge until the officers
      have emptied the intersection, parks beside the wrecks, winches both on and leaves
      westbound as one long vehicle. Nobody may enter until its tail is clear.
    - **Score.** The crash is logged as LEFT TURN, property damage only, and counts like any
      other crash against the safety score for 24 clock hours. It does not use the ordinary
      70 % blocked-lane factor (the scene sets capacity itself) and, like every crash event,
      does not change the predicted crashes a year that the renewal term uses.
    - **Only this crash gets the full scene.** Crashes from the crash model (item 39) are
      still drawn as the two-car sketch with a label.

43. **Contract 2 starts at 06:00, not 05:00,** and so runs 111 clock hours. With a 05:00 start
    the crash fell before 06:00, when the state route carries so little that nothing backed
    up (queues of 4 to 6). At 06:47 it is in the morning rush. Cheap to reverse: `startHour`
    and `durationClockHours` in `level2.properties`.

44. **The map closes in on the scene by itself, once.** When the crash's timetable is fixed
    (about 5 s of real time ahead at 1x) the camera glides to Hollow Brook Rd and zooms until
    about 250 world units show across, so the player sees the collision and can read the
    officers and the tow truck. It never zooms out, does not change the selected
    intersection, and any pan or zoom by the player takes over at once. The stage label
    ("POLICE DIRECTING TRAFFIC / TOW TRUCK IN 15 MIN") is drawn in the crossing's wide corner
    and kept on the sheet.

45. **Signals are drawn as real installations** (asked for; `app/SignalRenderer.java`), replacing
    one red-or-green dot on each of two corners.
    - **Layout, as US practice:** a mast-arm pole behind each of the four curb returns, its arm
      reaching over the approach that faces it across the intersection (far-side mounting). A
      head hangs over every approach lane. Three-section circular heads go over through lanes
      and over Route 74's shared through/left lanes; MUTCD gives a shared lane circular
      indications. Four-section flashing-yellow-arrow heads go over the cross streets'
      left-turn lanes (MUTCD 4D.20): a red arrow, then a flashing yellow arrow while left turns
      are permitted on green, then a steady yellow arrow. Approaches with one through lane get
      a second through head on the pole (MUTCD 4D.11). Each arm also carries a green
      street-name sign, and a controller cabinet stands on the south-east corner.
    - **Pedestrian countdown signals** sit on each pole for the two crosswalks beside it. There
      are still no pedestrians or pedestrian phases in the model, so they are display only.
      They walk with the parallel green: WALK until there is just time to cross at 3.5 ft/s
      (at least 4 s), then a flashing hand counts down to the end of the yellow
      (`SignalTiming.pedSignal`, tested).
    - **The safety upgrade shows:** once it is in, every head gets a backplate with a
      retroreflective yellow border, which is the main thing that upgrade buys.
    - **Police control:** every head flashes red, left-turn heads as red arrows, and the
      pedestrian signals go dark.
    - **Scale:** poles, arms, signs and the cabinet are to scale. Heads, pedestrian signals and
      sign lettering are symbols with a minimum size, so the lit lens reads at any zoom. A
      head is drawn as if tipped back from the driver: long side along the lane, red lens
      furthest down the road. Below 5 px per lane (the whole corridor, or a phone's opening
      view) each approach gets one small head beside its corner instead.
    - **Night:** lit lenses are drawn a second time over the night wash, so they glow.
    - **Drawn in code, not a sprite.** Each head must show any lens at a few pixels across,
      flash, take a backplate and count down; a sprite sheet would need a frame for every
      combination. The `signal_head` sprite and its placeholder are removed. Colours are new
      palette roles (`lamp_*`, `signal_*`, `ped_*`, `sign_green`) with hand-picked dark values,
      because a lamp or a black housing must not invert.
46. **A guided tour for Contract 1** (asked for; `app/Tour.java`).
    - **How it starts:** a TAKE THE TOUR button beside BEGIN CONTRACT on Contract 1's briefing,
      and a `?` button on the play screen's top bar for later. Contract 2 has neither: the
      tour teaches the tools, and Contract 2 uses the same ones.
    - **What it is:** a card that points at one control or readout at a time, with the rest of
      the screen dimmed and the target outlined in blue pencil. There are 28 stops: speed
      buttons, the four HUD readouts, the contract strip, the map, level of service and queues,
      jughandles, signals up close, zoom, key map, inspector, tabs, the three steppers, field vs
      draft, the time-space diagram, work orders, district, measures, log, status line, theme,
      and where to start. The jughandle and key-map stops are skipped where there is nothing to
      show. The tour moves the map and switches tabs itself, so the player never has to find
      the thing being explained.
    - **Numbers come from the game, not the text:** congestion weights from the congestion
      config, favorability weights and drift time from the favorability config, measure prices
      and work-zone hours from the risk rules, the length of the contract from the session. A
      retuned config cannot leave the tour saying something false.
    - **Three things to try:** press `>`, press `+` on the cycle, then REVERT the draft. Each
      moves on by itself 0.9 s after it is done; NEXT is always there for anyone who would
      rather read. Only the highlighted control takes clicks while the tour is up.
    - **It costs nothing:** the contract is paused for the whole tour, and on the way out the
      speed, map view, selection, tab and every draft are put back as they were. The work-order
      buttons are highlighted on one stop, so issuing and ordering are refused while the tour is
      up, with a status line saying why.
    - **Keys:** Esc ends, right arrow or Enter goes on, left arrow goes back. Pause and speed
      keys do nothing during the tour, so a stray Space cannot start the clock behind the card.
    - **Card placement:** below, above, right or left of the target, whichever fits; if none
      does (small phones), it docks to the top or bottom edge away from the target. The smoke
      test checks at all three sizes that every target is on screen, the card stays in the
      window and never covers the middle of what it points at.
47. **Fast forward replaces 8x** (asked for; `game/FastForward.java`, tested). The `>>24H`
    button (key `F`) runs 24 clock hours in 5 real seconds, then carries on at 1x.
    - **The speed curve.** With `u` the fraction of the 5 s gone, the rate in ticks per second
      is `r(u) = r0(1 - s) + r1 s + A b`, where `s = 3u² - 2u³` (smoothstep) hands the base
      rate over from the speed it started at (`r0`; 0 if paused) to 1x (`r1` = 6), and
      `b = 30u²(1 - u)²` is a bump with area 1. Both have zero slope at each end, so the speed
      starts and finishes exactly where it should, with no jolt. The area under the curve must
      be the ticks to cover, `N`, which fixes `A = N/T - (r0 + r1)/2`. For a day (4,320
      ticks) from 1x, `A` = 858 and the peak, half way, is 6 + 858 × 30/16 ≈ 1,615 ticks a
      second, about 270x. Position is the closed-form integral
      `T[r0(u - S) + r1 S + A B]`, with `S = u³ - u⁴/2` and `B = 10u³ - 15u⁴ + 6u⁵`
      (smootherstep).
    - **Driven by position, not rate.** Each frame the screen asks how many ticks should be
      done by now and runs the difference. A slow frame makes a bigger jump instead of
      making it late, so it always lands on the tick and in 5 s. This bypasses the normal
      clock's 48-ticks-a-frame cap. A tick costs well under a millisecond, so about 30 a frame
      at 60 fps keeps up: the smoke test sees 5.0 s at every size.
    - **Near the close.** If the contract closes within 24 hours, the press runs to the close
      instead, still in 5 s, and the report card follows. Hovering shows a red warning saying
      so (when it closes, and that the 5 s land there, not 24 hours ahead). A phone has no
      hover, so the button itself also turns red whenever a press would end the contract.
    - **If less is left than 1x would cover in 5 s** (under 30 ticks), `A` would go negative
      and the speed would dip below 1x. The time is shortened instead so that `A` = 0.
    - **Interrupting.** Any speed button (or the tour opening) stops a fast forward where it
      is. Pressing fast forward again while one runs does nothing.

## Contract 3, the road editor and previews

48. **Contract 3 is Route 58, Halsey to Port Arden** (asked for; `levels/level3.properties`).
    Five signals on an old four-lane road with a painted (flush) median. It has three faults
    and each needs a different tool:
    - **The signals are out of step:** cycles of 60, 90, 70, 80 and 100 s, offsets that match
      nothing. Retiming them to one cycle is the first step and the cheapest.
    - **Mill Lane is a pinch:** one lane each way where the rest of the road has two.
    - **Ferry Rd has heavy left turns and no left-turn lane; Depot Rd sends trucks round one
      corner.** The other four intersections already have short (30 m) left-turn bays in the
      median, so Ferry Rd stands out on the map as the one without.
    - **Balance** (pass mark 70, budget $3.0M, 8 seeds, `tools/Calibrate3`): as built 34;
      signals in step and nothing else 39; the three rebuilds without retiming 57-58; in step
      plus the Mill Lane lanes 44-45; in step, Mill Lane and Ferry Rd's left-turn lanes 69-70
      (on the line: renewed on some seeds); all of it with the Depot Rd slip lane 77-78. So
      the answer is what was asked for: sync, lanes, and "maybe even a slip lane", which is
      the margin. A green arrow at Ferry Rd is optional: bays alone score the same.
    - **REVIEW:** it follows Contract 2 (`next = level3` there) and has no successor.
49. **What a design is** (`sim/IntersectionDesign`). Per approach: through lanes, a left-turn
    bay and a right-turn bay (length in metres), a slip lane, the head over the left turn
    (shared, doghouse, flashing yellow arrow, protected-only arrows) and over the right turn
    (shared, right arrow). Per signal: up to six stages, each a set of the twelve movements
    (four approaches by left, through, right) that have green together, with a share of the
    green. The cycle, split and offset stay on the TIMING tab: state-route stages divide the
    main-street part of the cycle by their shares, cross-street stages the rest.
    - **Only the state route's lanes and bays can be changed.** Cross streets keep their lanes
      and the left-turn lane they have; they can get slip lanes, heads and stages. Rebuilding
      a side street is a different job with different owners, and the puzzle does not need it.
    - **A through lane runs the whole approach,** from the intersection before. It is priced by
      length ($70K per 100 m), which is why Mill Lane's two lanes are the dear part.
    - **Right turn on red is not modelled.** A right turn waits for its green unless it has a
      slip lane; that is what makes the slip lane worth its $180K.
50. **Traffic model for designed intersections** (`sim/FlowSimulation.designedCapacities`,
    `config/sim.properties` `design.*`). Contracts 1 and 2 run the old code path untouched;
    their numbers did not move (SolverTest, ContractTwoTest unchanged).
    - **Left turns that give way** move only when oncoming traffic lets them: none while the
      oncoming queue is discharging, at a quarter of a lane's rate once it has cleared, and two
      "sneakers" on the yellow. The first version let them trickle through a discharging queue,
      which no picture of real cars could match (the drawn queue ran to four times the model's).
    - **Without a bay,** a waiting left-turner holds up everyone behind in the lane it shares;
      the lane's capacity falls with the share of left-turners. A bay gets them out of the way;
      a bay shorter than the queue beside it is partly cut off, and one that overflows blocks
      the lane.
    - **A lane drop** caps through capacity at the lanes of the road beyond the intersection
      (Mill Lane upstream of a two-lane signal is still a one-lane road).
    - **Right-turners sharing the kerb lane** count as 1.6 through vehicles each.
51. **The road editor** (asked for; DESIGN tab, `app/DesignEditor`, `game/DesignEdits`). Only on
    contracts whose level offers REBUILD (`Level.editing()`): Contract 3 on.
    - **It edits a draft, drawn on the map in place of the live road,** under a banner. Traffic
      is hidden and the clock stops while the tab is open (the speed it had comes back on
      leaving). Each intersection keeps its own draft until confirmed or discarded.
    - **LANES tool.** Tap the road between two intersections to add a through lane there; `-`
      badges take one out (see 59, which replaced "tap a lane to take it out"). Round
      grips sit at the stop line in the median and at the kerb: drag one back along the road
      and a turn lane follows it (15 to 150 m, 5 m steps); drag it back to the stop line and
      the lane is removed. **REVIEW:** "dragging can extend a new lane or delete it" is turn
      lanes; a through lane is added or removed whole by a tap, because it runs to the next
      intersection.
    - **SLIP LANES tool.** Tap a corner to add or remove the slip lane round it.
    - **SIGNALS tool.** Pick the head over each turn; build stages on a grid of L/T/R buttons
      for each approach, with a share, UP and X on each stage, ADD A STAGE, and one-press
      ADD LEFT-TURN PHASE (doghouse heads and a stage with both left turns, before their
      through traffic). The map draws the picked stage as arrows through the box: green runs
      free, dashed amber gives way.
    - **Every map gesture has a panel control** (steppers and buttons at the usual 44 px), so
      it works on a phone where lanes are a few pixels wide.
    - **Edits keep a design buildable where they can:** a head with an arrow brings a bay; a
      bay that goes takes its head; a protected-only head leaves every stage where oncoming
      traffic runs and gets a stage of its own. What is left for the player is listed in red
      under the price ("Stage 2: the state route and the cross street have green together").
    - **Price and confirm.** The draft is priced item by item as it changes (mobilisation $40K
      once, then each lane, bay, slip lane and head). CONFIRM orders it
      (`GameCommand.Redesign`): 24 clock hours of work zone at 60% capacity if pavement or
      heads change; if only stages change it is a $12K controller job, in the field at once.
52. **Construction is drawn as it goes** (asked for; `MapRenderer.drawConstruction`). The new
    layout is drawn over the old from the intersection outwards, reaching the far end of
    whatever it changes as the 24 hours run out, with barrels at the paving front and
    "WORK ZONE 12h 50% BUILT" under the intersection. Traffic stays on the old lanes until
    the work zone clears; then the model switches to the new design and the cars use it.
53. **Signal heads follow the design** (asked for; `SignalRenderer.drawDesigned`). Over a
    left-turn lane: a five-section doghouse (red ball over yellow and green arrows beside
    yellow and green balls), a four-section flashing-yellow-arrow head, or three arrows; over
    a right-turn bay with a phase of its own, three right arrows. Each shows what the model is
    telling that movement (`FlowSimulation.indication`). Pedestrian signals at a staged signal
    still follow the plain two-phase timing.
54. **Slip lanes** (`MapGeometry.slip`, `RoadRenderer.slipLane`). An auxiliary lane opens beside
    the kerb lane 75 m before the stop line over a 20 m taper, turns from 30 m back round a
    raised island and joins 30 m past the intersection behind a give-way line. The 75 m matters:
    a shorter one was shut off by the stop-line queue it was meant to bypass.
55. **Every predefined project is previewed before it is confirmed** (asked for, all
    contracts). Picking a measure opens its confirmation as before and the map now shows the
    road as the measure would leave it, under "PREVIEW: ... (NOT BUILT)", gliding in if the
    view is far out. CANCEL, CONFIRM, picking another intersection or leaving the tab ends it.
    - **How:** `GameSession.previewOf` returns a `FlowSimulation.drawingCopy()`: the live
      layout and timing with the measure applied and no traffic. It cannot be run (`tick()`
      throws) and nothing done to it reaches the game. The renderers draw it through
      `MapRenderer.Frame.proposal`; the editor's draft uses the same path.
    - **Measures that leave the layout alone** (cameras, the safety upgrade) show the live road
      and the confirmation says there is nothing new to draw.
    - **The game keeps running under a preview** (it is a glance); the editor stops the clock.
56. **Realigning Contract 2's cross street curves it** (asked for; `MapGeometry.setSkew`,
    `RealignmentCurveTest`). The street's far ends stay where they were. Each leg runs square
    for 30 m from the route, then swings over an S-curve back onto its old line by 220 m out,
    keeping its lane width all the way. The roundabout conversion squares the crossing the same
    way. Cars follow the curve because they are drawn through the same warp.
57. **Steppers land on their grid.** Contract 3's signals start on odd seconds (offsets of
    12, 33 and 71 s). A press of `+` or `-` on a value off the 5 s (or 2%) grid now moves to the next
    grid line that way instead of keeping the odd remainder forever, so an offset of 30 can
    be reached from 33. Values already on the grid step as before, so Contracts 1 and 2 are
    unchanged.
58. **The time-space diagram draws the through green.** At a signal with a leading left-turn
    stage the bar starts when eastbound through traffic gets its green, not at the offset, so
    the diagram still shows whether platoons arrive on green.
59. **A lane is added by a click on the road, anywhere between two intersections** (asked for:
    "click on any road segment between intersections and add a lane between the two"; it had
    taken selecting the intersection downstream first). In the LANES tool:
    - **A tap on the pavement adds a lane on the side tapped,** for the whole stretch between
      the two intersections, whichever intersection is selected. The south side is eastbound,
      the north side westbound. Under a mouse the lane it would add is tinted green first.
    - **The lane goes into the draft of the intersection the stretch runs up to** (a lane is
      part of the approach of the intersection downstream: that is the model, and the pricing).
      That intersection becomes the selected one, so its draft and price are in the panel, and
      the status line says which draft changed. The map does not move.
    - **Every stretch carries `- n +`** on its verge, n being its lanes (blue where the draft
      differs from the field). The pair sits at the middle of the part of the stretch that is
      on screen, so it is in view close in and far out.
    - **Removing is by a `-`** (the stretch's, or the one on each lane at the selected stop
      line), no longer by a tap on a lane: a tap on the road cannot mean both, and adding is
      the common one. **REVIEW:** this reverses "removing lanes by clicking on them" from the
      first editor; the `-` on each lane is what is left of it.
    - **The `+` that stood on the verge at the stop line is gone:** the stretch's own does it.
    - **The map draws every draft at once** (`GameSession.previewOf(IntersectionDesign[])`),
      since one click can now start a draft at an intersection other than the selected one.
      The banner counts them.
    - **CONFIRM ALL DRAFTS** appears when there is a draft beyond the one in the panel, with
      the total and the names, and orders one rebuild per intersection. It is disabled while
      any of them cannot be built; a rebuild the budget refuses is reported and keeps its draft.
