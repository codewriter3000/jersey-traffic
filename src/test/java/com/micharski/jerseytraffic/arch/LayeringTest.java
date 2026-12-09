package com.micharski.jerseytraffic.arch;

import com.micharski.jerseytraffic.sim.FlowSimulation;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the hard constraints on structure by reading the compiled classes:
 * the simulation and game rules never touch JavaFX (so they run headless), the theme layer
 * holds no game logic, and the simulation does not depend on the game built on top of it.
 */
class LayeringTest {

    private static final String BASE = "com/micharski/jerseytraffic/";

    private static Path classesRoot() throws URISyntaxException {
        return Path.of(FlowSimulation.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    /** Class files under a package whose constant pool mentions any of the given names. */
    private static List<String> offenders(String pkg, String... forbidden) throws IOException, URISyntaxException {
        Path dir = classesRoot().resolve(BASE + pkg);
        List<String> out = new ArrayList<>();
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".class"))::iterator) {
                String body = new String(Files.readAllBytes(f), StandardCharsets.ISO_8859_1);
                for (String name : forbidden) {
                    if (body.contains(name)) {
                        out.add(dir.relativize(f) + " -> " + name);
                    }
                }
            }
        }
        return out;
    }

    private static void assertClean(String pkg, String... forbidden) throws IOException, URISyntaxException {
        List<String> bad = offenders(pkg, forbidden);
        assertTrue(bad.isEmpty(), pkg + " must not depend on: " + bad);
    }

    @Test
    void headlessLayersNeverReferenceJavaFxOrAwt() throws Exception {
        for (String pkg : new String[] {"sim", "game", "viz", "theme", "assets", "util"}) {
            assertClean(pkg, "javafx/", "java/awt/", "javax/swing/");
        }
    }

    @Test
    void simulationDoesNotKnowAboutTheGameOrTheScreen() throws Exception {
        assertClean("sim", BASE + "game/", BASE + "app/", BASE + "viz/", BASE + "theme/", BASE + "assets/");
        assertClean("game", BASE + "app/", BASE + "viz/", BASE + "theme/", BASE + "assets/");
    }

    @Test
    void themeAndAssetsHoldNoGameLogic() throws Exception {
        assertClean("theme", BASE + "sim/", BASE + "game/", BASE + "app/");
        assertClean("assets", BASE + "sim/", BASE + "game/", BASE + "app/");
    }

    @Test
    void onlyTheAppLayerDraws() throws Exception {
        assertTrue(!offenders("app", "javafx/").isEmpty(), "sanity: the scan does find JavaFX in the app layer");
    }
}
