package com.micharski.jerseytraffic.sim;

/**
 * A crash scene at one intersection and its timetable, in simulation ticks. Until shortly
 * before the crash the timetable is a forecast: it follows the signal, so it moves if the
 * signal is retimed. From then on it is fixed, so the picture can set the crash up.
 *
 * @param intersection where it happens
 * @param crashTick    the crash: both inside lanes of the state route are blocked from here on
 * @param policeTick   police arrive and take over from the signal
 * @param holdTick     officers stop all traffic so the tow truck can work
 * @param towTick      the tow truck is in place
 * @param loadedTick   the tow truck leaves with both cars
 * @param clearTick    the intersection reopens and the signal takes over again
 * @param live         true once the timetable is fixed
 */
public record Scene(int intersection, long crashTick, long policeTick, long holdTick, long towTick,
                    long loadedTick, long clearTick, boolean live) {

    /** What is going on at the scene. */
    public enum Stage {
        /** Not yet: traffic is normal. */
        PENDING,
        /** Crashed, nobody in charge: drivers squeeze past on their own, under the signal. */
        CRASH,
        /** Officers direct traffic past the wrecks. */
        POLICE,
        /** Officers have stopped everyone while the tow truck works. */
        HOLD,
        /** Over: traffic is normal again. */
        CLEARED;

        /** The wrecks are in the road. */
        public boolean blocking() {
            return this == CRASH || this == POLICE || this == HOLD;
        }

        /** Officers, not the signal, say who goes. */
        public boolean policeInCharge() {
            return this == POLICE || this == HOLD;
        }
    }

    public Stage stageAt(long tick) {
        if (!live || tick < crashTick) {
            return Stage.PENDING;
        }
        if (tick < policeTick) {
            return Stage.CRASH;
        }
        if (tick < holdTick) {
            return Stage.POLICE;
        }
        return tick < clearTick ? Stage.HOLD : Stage.CLEARED;
    }

    Scene locked() {
        return new Scene(intersection, crashTick, policeTick, holdTick, towTick, loadedTick, clearTick, true);
    }
}
