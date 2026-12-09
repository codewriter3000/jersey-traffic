package com.micharski.jerseytraffic.assets;

import com.micharski.jerseytraffic.assets.AssetManifest.Sprite;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AssetManifestTest {

    private final AssetManifest manifest = AssetManifest.load();

    /** Width and height from a PNG's IHDR chunk; avoids needing an image toolkit in a headless test. */
    private static int[] pngSize(String resource) throws IOException {
        try (InputStream in = AssetManifest.class.getResourceAsStream(resource)) {
            assertNotNull(in, "missing sprite file " + resource);
            DataInputStream d = new DataInputStream(in);
            assertEquals(0x89504E470D0A1A0AL, d.readLong(), resource + " is a PNG");
            d.readInt();
            d.readInt();
            return new int[] {d.readInt(), d.readInt()};
        }
    }

    @Test
    void everySpriteTheGameAsksForIsInTheManifest() {
        for (String name : SpriteNames.REQUIRED) {
            assertNotNull(manifest.sprite(name), name);
        }
    }

    @Test
    void everyRowPointsAtAPngOfTheDeclaredSize() throws IOException {
        for (Sprite s : manifest.all()) {
            int[] size = pngSize(s.resourcePath());
            assertEquals(s.frameWidth() * s.frames(), size[0], s.name() + " sheet width");
            assertEquals(s.frameHeight(), size[1], s.name() + " sheet height");
            if (s.darkResourcePath() != null) {
                int[] dark = pngSize(s.darkResourcePath());
                assertEquals(size[0], dark[0], s.name() + " dark sheet width");
                assertEquals(size[1], dark[1], s.name() + " dark sheet height");
            }
        }
    }

    @Test
    void placeholdersAreClearlyNamed() {
        for (Sprite s : manifest.all()) {
            assertTrue(s.file().startsWith("placeholder_"), s.file()
                    + " - when final art replaces a placeholder, update this test or keep the manifest row name");
        }
    }

    @Test
    void animatedSpritesRunAtFlipbookRates() {
        for (Sprite s : manifest.all()) {
            if (s.animated()) {
                assertTrue(s.fps() >= 8 && s.fps() <= 12, s.name() + " fps " + s.fps());
            }
        }
    }

    @Test
    void frameSelectionLoopsOrHolds() {
        Sprite car = manifest.sprite(SpriteNames.CAR_A);
        assertEquals(0, car.frameAt(0));
        assertEquals(1, car.frameAt(1.0 / car.fps()));
        assertEquals(0, car.frameAt(car.frames() / car.fps()));
        Sprite stamp = manifest.sprite(SpriteNames.STAMP_PASS);
        assertEquals(0, stamp.frameAtOnce(0));
        assertEquals(stamp.frames() - 1, stamp.frameAtOnce(60));
        assertEquals(0, manifest.sprite(SpriteNames.SIGNAL_HEAD).frameAt(5), "state-driven sprites do not animate");
    }

    @Test
    void aNewRowNeedsNoCodeChange() throws IOException {
        String csv = "# comment\nname,file,frame_width,frame_height,frames,fps,tint,dark_file\n"
                + "vehicle_bus,final_bus.png,48,16,8,12,ink,final_bus_dark.png\n";
        AssetManifest m = AssetManifest.parse(new BufferedReader(new StringReader(csv)));
        Sprite bus = m.sprite("vehicle_bus");
        assertEquals(384, bus.sheetWidth());
        assertEquals(8, bus.frames());
        assertTrue(bus.darkResourcePath().endsWith("final_bus_dark.png"));
    }

    @Test
    void badRowsFailLoudly() {
        String csv = "name,file,frame_width,frame_height,frames,fps,tint,dark_file\nx,x.png,0,16,1,0,ink,\n";
        assertThrows(RuntimeException.class, () -> AssetManifest.parse(new BufferedReader(new StringReader(csv))));
    }
}
