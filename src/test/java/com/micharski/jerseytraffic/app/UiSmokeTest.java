package com.micharski.jerseytraffic.app;

import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Runs {@link UiSmoke} in a child JVM at desktop and phone sizes. Opens real windows, so it is
 * off by default: {@code xvfb-run -a mvn test -Dui.smoke=true -Dtest=UiSmokeTest}. Screenshots
 * land in {@code target/ui-smoke/<name>/}.
 */
@EnabledIfSystemProperty(named = "ui.smoke", matches = "true")
class UiSmokeTest {

    @ParameterizedTest
    @CsvSource({
            "desktop-light, 1120x700, light",
            "phone-landscape-dark, 800x360, dark",
            "phone-portrait-light, 390x844, light"})
    void scriptedRun(String name, String size, String theme) throws Exception {
        Path out = Path.of("target", "ui-smoke", name).toAbsolutePath();
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        List<String> cmd = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", classpath,
                "-Dprism.order=sw",
                "--enable-native-access=ALL-UNNAMED",
                UiSmokeLauncher.class.getName(), out.toString(), "--size=" + size, "--theme=" + theme));
        File log = out.resolveSibling(name + ".log").toFile();
        Files.createDirectories(out);
        Process process = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(log).start();
        int exit = process.waitFor();
        assertEquals(0, exit, "UI smoke run '" + name + "' failed; see " + log + " and " + out.resolve("result.txt"));
    }
}
