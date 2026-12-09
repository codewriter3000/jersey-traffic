package com.micharski.jerseytraffic.assets;

import java.util.List;

/** Logical sprite names the renderer asks for. Each must have a row in the manifest. */
public final class SpriteNames {

    public static final String CAR_A = "vehicle_car_a";
    public static final String CAR_B = "vehicle_car_b";
    public static final String TRUCK = "vehicle_truck";
    public static final String SIGNAL_HEAD = "signal_head";
    public static final String ROUNDABOUT_ISLAND = "roundabout_island";
    public static final String WORK_ZONE_BARREL = "work_zone_barrel";
    public static final String CAMERA_POLE = "camera_pole";
    public static final String NORTH_ARROW = "north_arrow";
    public static final String PAPER_GRAIN = "paper_grain";
    public static final String STAMP_PASS = "stamp_pass";
    public static final String STAMP_FAIL = "stamp_fail";

    /** Frame order inside {@link #SIGNAL_HEAD}. */
    public static final int SIGNAL_FRAME_GREEN = 0;
    public static final int SIGNAL_FRAME_YELLOW = 1;
    public static final int SIGNAL_FRAME_RED = 2;

    public static final List<String> REQUIRED = List.of(CAR_A, CAR_B, TRUCK, SIGNAL_HEAD, ROUNDABOUT_ISLAND,
            WORK_ZONE_BARREL, CAMERA_POLE, NORTH_ARROW, PAPER_GRAIN, STAMP_PASS, STAMP_FAIL);

    private SpriteNames() {
    }
}
