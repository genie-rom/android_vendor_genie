package dev.agent.core;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** The phone's date, time and time zone, for the models, which have no clock of their own. */
final class Clock {
    private static final DateTimeFormatter FORMAT =
            DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, h:mm a ('UTC'xxx)", Locale.ENGLISH);

    private Clock() {}

    /** An instructions line, e.g. "Now: Tuesday 8 December 2026, 7:58 PM (UTC+05:30, Asia/Kolkata)." */
    static String line() {
        ZonedDateTime now = ZonedDateTime.now();
        String s = now.format(FORMAT);
        return "Now: " + s.substring(0, s.length() - 1) + ", " + now.getZone().getId() + ").";
    }
}
