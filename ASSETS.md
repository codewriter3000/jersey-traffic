# ASSETS

Every image in the game is a **generated placeholder**. Final art is hand-drawn and drops in
without touching code: replace a PNG, or add a PNG and edit one row of the manifest.

- Manifest: `src/main/resources/com/micharski/jerseytraffic/assets/manifest.csv`
- Sprites: `src/main/resources/com/micharski/jerseytraffic/assets/sprites/`
- Font: `src/main/resources/com/micharski/jerseytraffic/fonts/` (Overpass Mono, SIL OFL 1.1, licence in `OFL.txt`)
- Colours: `src/main/resources/com/micharski/jerseytraffic/skin/palette.properties`

## Manifest columns

| Column | Meaning |
|---|---|
| `name` | Logical name the game asks for. Do not rename; the list is in `assets/SpriteNames.java`. |
| `file` | PNG file in `assets/sprites/`. |
| `frame_width`, `frame_height` | Size of one frame in pixels. |
| `frames` | Frames in the sheet, laid left to right in one row. |
| `fps` | Flipbook rate. `0` means the game picks the frame from game state (see notes). Keep animated sheets at 8 to 12. |
| `tint` | `ink`: pencil art; the dark theme inverts its lightness automatically. `none`: coloured art, drawn as-is in both themes. |
| `dark_file` | Optional hand-drawn dark-theme sheet with the same layout. Blank means automatic. |

The sheet must be exactly `frame_width x frames` wide and `frame_height` tall. The app refuses
to start with a message naming the sprite if it is not, and `AssetManifestTest` checks the same
thing during `mvn test`.

## Current sprites

| Name | Placeholder file | Frame (px) | Frames | fps | Tint | Used for | Drawing notes |
|---|---|---|---|---|---|---|---|
| `vehicle_car_a` | `placeholder_vehicle_car_a.png` | 32 x 16 | 4 | 10 | ink | Most vehicle symbols | Top view, nose pointing right (east). Frames are a wobble loop. |
| `vehicle_car_b` | `placeholder_vehicle_car_b.png` | 32 x 16 | 4 | 10 | ink | Second car style | Same orientation. |
| `vehicle_truck` | `placeholder_vehicle_truck.png` | 44 x 16 | 4 | 10 | ink | Occasional truck | Same orientation. Drawn longer than a car in proportion to its frame width. |
| `signal_head` | `placeholder_signal_head.png` | 20 x 20 | 3 | 0 | none | Signal at each intersection | Frame 0 green, 1 yellow, 2 red. The game picks the frame. |
| `roundabout_island` | `placeholder_roundabout_island.png` | 64 x 64 | 1 | 0 | ink | Centre of a roundabout | Centred, transparent outside the circle. |
| `work_zone_barrel` | `placeholder_work_zone_barrel.png` | 16 x 16 | 2 | 8 | none | Ring of barrels during construction | Two-frame flash. |
| `camera_pole` | `placeholder_camera_pole.png` | 16 x 24 | 1 | 0 | ink | Red-light camera | |
| `north_arrow` | `placeholder_north_arrow.png` | 48 x 48 | 1 | 0 | ink | Top-left of the map sheet | |
| `paper_grain` | `placeholder_paper_grain.png` | 256 x 256 | 1 | 0 | ink | Tiled over the map paper | Must tile seamlessly. Mostly transparent. |
| `stamp_pass` | `placeholder_stamp_pass.png` | 320 x 160 | 6 | 12 | none | Report card stamp | Plays once and holds on the last frame. Last frame is the finished stamp. |
| `stamp_fail` | `placeholder_stamp_fail.png` | 320 x 160 | 6 | 12 | none | Report card stamp | Same. |

## Replacing a placeholder

1. Draw the sheet at the frame size and frame count in the table (or any size you like).
2. Save it in `assets/sprites/` under a final name, for example `vehicle_car_a.png`.
3. Edit that sprite's row in `manifest.csv`: set `file`, and `frame_width`, `frame_height`,
   `frames`, `fps` if they changed. Add a `dark_file` if you drew a dark-theme version.
4. Delete the old `placeholder_*.png`.
5. Run `mvn test`. `AssetManifestTest.placeholdersAreClearlyNamed` will fail on purpose for the
   first final file: it exists so nobody ships a placeholder by accident. Delete that one test
   method (or narrow it to the rows that are still placeholders).

On-screen size is set by the map, not by the pixel size of the art: every car is drawn
`MapGeometry.VEHICLE_LENGTH` world units long (24, about 16 m at the map's scale: symbols are
exaggerated, like lane widths, so they read on a phone) and every truck 1.25 times that, with the
height following the frame's aspect ratio. Art can therefore be redrawn at any resolution (for example 64 x 32 car frames);
only the manifest row changes.

## Regenerating the placeholders

```
mvn -q test-compile
java -Djava.awt.headless=true -cp target/classes:target/test-classes \
    com.micharski.jerseytraffic.tools.GeneratePlaceholders \
    src/main/resources/com/micharski/jerseytraffic/assets/sprites
```

The generator lives in the test tree (`src/test/java/.../tools/GeneratePlaceholders.java`) and
is not part of the shipped game.

## Not sprites

Roads, lane lines, jughandle ramps, dimension lines, title blocks, the grid, level-of-service
badges and the time-space diagram are drawn in code with the palette colours and a wobbling
"pencil" stroke (`app/Pencil.java`, `app/MapRenderer.java`). They follow the theme automatically.
