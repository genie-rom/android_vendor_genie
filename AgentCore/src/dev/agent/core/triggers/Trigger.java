/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.triggers;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * One trigger the owner set up: when an event happens, Genie runs a task, with
 * only the tools it was given. Stored by TriggerStore; matched and run by Triggers.
 *
 * "when" holds the kind's own fields:
 *   TIME          at (epoch ms, one-shot) or cron (five-field expression, repeating)
 *   NOTIFICATION  app (label or package, required), contains (words, any of them; may be empty)
 *   CALL          from (contact name or number; empty means anyone), event ("missed" or "incoming")
 */
public final class Trigger {
    public enum Kind {
        TIME, NOTIFICATION, CALL;

        String id() { return name().toLowerCase(Locale.ROOT); }

        static Kind of(String id) { return valueOf(id.toUpperCase(Locale.ROOT)); }
    }

    long id;
    final Kind kind;
    final JSONObject when;
    final String task;
    final List<String> tools;
    /** Removed after the first firing that acted (a one-shot time trigger after it fires). */
    final boolean once;
    final long createdAt;
    /** No events after this time; 0 means no end. */
    final long until;
    /** Time of the newest event handled, so an event seen twice runs once. */
    long lastEventAt;

    Trigger(long id, Kind kind, JSONObject when, String task, List<String> tools, boolean once,
            long createdAt, long until, long lastEventAt) {
        this.id = id;
        this.kind = kind;
        this.when = when;
        this.task = task;
        this.tools = Collections.unmodifiableList(new ArrayList<>(tools));
        this.once = once;
        this.createdAt = createdAt;
        this.until = until;
        this.lastEventAt = lastEventAt;
    }

    public long id() { return id; }

    boolean expired(long now) { return until > 0 && now > until; }

    /** One line for the owner and the model, such as "#3 when a notification from IndiGo ...". */
    public String describe() {
        StringBuilder b = new StringBuilder("#").append(id).append(" ").append(condition());
        if (until > 0) b.append(", until ").append(format(until));
        b.append(": ").append(task);
        b.append(tools.isEmpty() ? " (no tools: it can only tell you)" : " (tools: " + String.join(", ", tools) + ")");
        return b.toString();
    }

    /** The "when" part in words. */
    String condition() {
        switch (kind) {
            case TIME: {
                long at = when.optLong("at");
                return at > 0 ? "at " + format(at) : "on the schedule " + when.optString("cron") + " (cron)";
            }
            case NOTIFICATION: {
                String words = words(when.optJSONArray("contains"));
                return "when a notification from " + when.optString("app")
                        + (words.isEmpty() ? "" : " mentions " + words) + " comes in";
            }
            case CALL: {
                String from = when.optString("from");
                return "on a " + when.optString("event") + " call from " + (from.isEmpty() ? "anyone" : from);
            }
            default:
                return kind.id();
        }
    }

    static String format(long ms) {
        return new SimpleDateFormat("EEE d MMM, h:mm a", Locale.ENGLISH).format(new Date(ms));
    }

    private static String words(JSONArray a) {
        List<String> out = new ArrayList<>();
        for (int i = 0; a != null && i < a.length(); i++) out.add("\"" + a.optString(i) + "\"");
        return String.join(" or ", out);
    }
}
