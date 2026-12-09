package com.micharski.jerseytraffic.theme;

/** The two skins. Switching is purely cosmetic. */
public enum ThemeMode {
    LIGHT, DARK;

    public ThemeMode other() {
        return this == LIGHT ? DARK : LIGHT;
    }
}
