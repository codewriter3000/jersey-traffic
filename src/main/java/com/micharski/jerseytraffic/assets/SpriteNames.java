package com.micharski.jerseytraffic.assets;

import java.util.List;

/** Logical sprite names the renderer asks for. Each must have a row in the manifest. */
public final class SpriteNames {

    public static final String CAR_A = "vehicle_car_a";
    public static final String CAR_B = "vehicle_car_b";
    public static final String TRUCK = "vehicle_truck";
    /** The crash scene: the two cars after the crash, a police car, the tow truck, an officer on foot, a flare. */
    public static final String WRECK_A = "vehicle_wreck_a";
    public static final String WRECK_B = "vehicle_wreck_b";
    public static final String POLICE = "vehicle_police";
    public static final String TOW = "vehicle_tow";
    public static final String OFFICER = "scene_officer";
    public static final String FLARE = "scene_flare";
    public static final String ROUNDABOUT_ISLAND = "roundabout_island";
    public static final String WORK_ZONE_BARREL = "work_zone_barrel";
    public static final String CAMERA_POLE = "camera_pole";
    public static final String NORTH_ARROW = "north_arrow";
    public static final String PAPER_GRAIN = "paper_grain";
    public static final String STAMP_PASS = "stamp_pass";
    public static final String STAMP_FAIL = "stamp_fail";

    /** Frame order inside {@link #POLICE}: lights off, then the two beats of the light bar. */
    public static final int POLICE_FRAME_OFF = 0;
    public static final int POLICE_FRAME_BEAT = 1;
    /** Frame order inside {@link #OFFICER}: stop, then the two beats of waving traffic on. */
    public static final int OFFICER_FRAME_STOP = 0;
    public static final int OFFICER_FRAME_GO = 1;

    public static final List<String> REQUIRED = List.of(CAR_A, CAR_B, TRUCK, WRECK_A, WRECK_B, POLICE, TOW,
            OFFICER, FLARE, ROUNDABOUT_ISLAND, WORK_ZONE_BARREL, CAMERA_POLE, NORTH_ARROW,
            PAPER_GRAIN, STAMP_PASS, STAMP_FAIL);

    private SpriteNames() {
    }
}
