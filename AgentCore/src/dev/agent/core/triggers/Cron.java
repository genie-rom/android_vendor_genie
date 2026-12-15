/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.triggers;

import java.util.BitSet;
import java.util.Calendar;
import java.util.Locale;

/**
 * A standard five-field cron expression, in the phone's local time:
 * minute (0-59), hour (0-23), day of month (1-31), month (1-12 or JAN-DEC),
 * day of week (0-7 or SUN-SAT; 0 and 7 are Sunday). Each field takes *, a value,
 * a range a-b, a step (* /n, a-b/n, a/n) or a comma list of those. As in cron,
 * when both day fields are restricted a day matching either one counts.
 */
final class Cron {
    private static final String[] MONTHS =
            {"JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC"};
    private static final String[] WEEKDAYS = {"SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT"};
    private static final int YEARS_AHEAD = 5;

    private final BitSet minutes, hours, days, months, weekdays;
    private final boolean anyDay, anyWeekday;

    private Cron(String[] f) {
        minutes = field(f[0], 0, 59, null);
        hours = field(f[1], 0, 23, null);
        days = field(f[2], 1, 31, null);
        months = field(f[3], 1, 12, MONTHS);
        BitSet dow = field(f[4], 0, 7, WEEKDAYS);
        if (dow.get(7)) dow.set(0);
        dow.clear(7);
        weekdays = dow;
        anyDay = f[2].equals("*");
        anyWeekday = f[4].equals("*");
    }

    /** Parses an expression; throws IllegalArgumentException saying what is wrong. */
    static Cron parse(String expr) {
        String[] f = expr.trim().toUpperCase(Locale.ROOT).split("\\s+");
        if (f.length != 5) {
            throw new IllegalArgumentException("a cron expression has 5 fields (minute hour day month weekday), not "
                    + f.length);
        }
        return new Cron(f);
    }

    /** The first matching minute after the given time, or -1 if none within a few years. */
    long next(long afterMs) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(afterMs);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        c.add(Calendar.MINUTE, 1);
        int lastYear = c.get(Calendar.YEAR) + YEARS_AHEAD;
        while (c.get(Calendar.YEAR) <= lastYear) {
            if (!months.get(c.get(Calendar.MONTH) + 1)) {
                c.set(Calendar.DAY_OF_MONTH, 1);
                startOfDay(c);
                c.add(Calendar.MONTH, 1);
            } else if (!dayMatches(c)) {
                startOfDay(c);
                c.add(Calendar.DAY_OF_MONTH, 1);
            } else if (!hours.get(c.get(Calendar.HOUR_OF_DAY))) {
                c.set(Calendar.MINUTE, 0);
                c.add(Calendar.HOUR_OF_DAY, 1);
            } else if (!minutes.get(c.get(Calendar.MINUTE))) {
                c.add(Calendar.MINUTE, 1);
            } else {
                return c.getTimeInMillis();
            }
        }
        return -1;
    }

    private boolean dayMatches(Calendar c) {
        boolean dom = days.get(c.get(Calendar.DAY_OF_MONTH));
        boolean dow = weekdays.get(c.get(Calendar.DAY_OF_WEEK) - 1);
        if (anyDay && anyWeekday) return true;
        if (anyDay) return dow;
        if (anyWeekday) return dom;
        return dom || dow;
    }

    private static void startOfDay(Calendar c) {
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
    }

    private static BitSet field(String spec, int min, int max, String[] names) {
        BitSet bits = new BitSet(max + 1);
        for (String part : spec.split(",")) {
            String range = part;
            int step = 1;
            int slash = part.indexOf('/');
            if (slash >= 0) {
                range = part.substring(0, slash);
                step = number(part.substring(slash + 1), 1, max, null);
            }
            int from, to;
            if (range.equals("*")) {
                from = min;
                to = max;
            } else if (range.contains("-")) {
                String[] ab = range.split("-", 2);
                from = number(ab[0], min, max, names);
                to = number(ab[1], min, max, names);
            } else {
                from = number(range, min, max, names);
                to = slash >= 0 ? max : from;
            }
            if (from > to) throw new IllegalArgumentException("range " + range + " runs backwards");
            for (int v = from; v <= to; v += step) bits.set(v);
        }
        return bits;
    }

    private static int number(String s, int min, int max, String[] names) {
        if (names != null) {
            for (int i = 0; i < names.length; i++) {
                if (names[i].equals(s)) return names == MONTHS ? i + 1 : i;
            }
        }
        int v;
        try {
            v = Integer.parseInt(s);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("\"" + s + "\" is not a number");
        }
        if (v < min || v > max) throw new IllegalArgumentException(v + " is outside " + min + "-" + max);
        return v;
    }
}
