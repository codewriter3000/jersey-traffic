package com.micharski.jerseytraffic.sim;

/**
 * Maps simulation ticks to the sped-up clock of day. Traffic itself moves in real seconds
 * (one tick = one second); only the day/night demand cycle is compressed.
 */
public record SimClock(int secondsPerClockHour, double startHour) {

    private static final String[] DAYS = {"MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"};

    public double hoursElapsed(long tick) {
        return tick / (double) secondsPerClockHour;
    }

    public double hourOfDay(long tick) {
        double h = (startHour + hoursElapsed(tick)) % 24.0;
        return h < 0 ? h + 24.0 : h;
    }

    /** 0 on the first calendar day; increments each midnight. */
    public int dayIndex(long tick) {
        return (int) Math.floor((startHour + hoursElapsed(tick)) / 24.0);
    }

    public String dayName(long tick) {
        return DAYS[Math.floorMod(dayIndex(tick), DAYS.length)];
    }

    /** Clock time as {@code HH:MM}. */
    public String timeLabel(long tick) {
        double h = hourOfDay(tick);
        int hh = (int) Math.floor(h);
        int mm = (int) Math.floor((h - hh) * 60.0 + 1e-6);
        return (hh < 10 ? "0" : "") + hh + ":" + (mm < 10 ? "0" : "") + mm;
    }

    public long ticksForClockHours(double hours) {
        return Math.round(hours * secondsPerClockHour);
    }
}
