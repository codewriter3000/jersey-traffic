package com.micharski.jerseytraffic.game;

/** Everything the Chief Highway Engineer can order. Rules for each live in {@code config/measures.properties}. */
public enum MeasureType {
    SIGNAL_RETIMING("SIGNAL RETIMING"),
    ROUNDABOUT("ROUNDABOUT CONVERSION"),
    ROAD_WIDENING("ADD TRAVEL LANE"),
    PHOTO_ENFORCEMENT("RED-LIGHT CAMERAS"),
    BIKE_LANE("BIKE LANE"),
    REALIGNMENT("REALIGN CROSS STREET"),
    SAFETY_UPGRADE("SIGNAL SAFETY UPGRADE"),
    /** Rebuild an intersection to the player's own design; priced from the changes ({@link DesignPricing}). */
    REBUILD("REBUILD INTERSECTION");

    private final String label;

    MeasureType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
