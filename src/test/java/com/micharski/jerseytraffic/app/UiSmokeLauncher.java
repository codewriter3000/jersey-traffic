package com.micharski.jerseytraffic.app;

/**
 * Plain main class for {@link UiSmoke}. The java launcher refuses to start a class that extends
 * Application straight from the class path, so the child JVM enters here instead.
 */
public final class UiSmokeLauncher {

    private UiSmokeLauncher() {
    }

    public static void main(String[] args) {
        UiSmoke.main(args);
    }
}
