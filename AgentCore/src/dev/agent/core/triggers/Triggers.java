/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.triggers;

import android.content.Context;
import android.util.Log;

import dev.agent.core.notifications.NotificationLog;
import dev.agent.core.notifications.Redact;
import dev.agent.core.tools.Toolbox;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Genie's triggers: things the owner asked it to do later, or when something
 * comes in. Each one is an event to wait for (a time, a notification, a call)
 * and a task in plain words that the agent runs, unattended, when it happens.
 *
 * Matching is cheap and done here, on the phone; the model runs only for an
 * event that matches (TriggerRunner). Event sources call in: NotificationListener
 * (onNotification), CallWatcher (onCall) and TriggerReceiver (onTime, and armAll
 * at boot and when the clock changes).
 */
public final class Triggers {
    private static final String TAG = "AgentCore";
    private static final String TIME_FORMAT = "yyyy-MM-dd HH:mm";
    private static final int MAX_TRIGGERS = 50;
    private static final int MAX_TASK_CHARS = 1000;

    private static Triggers instance;

    private final Context context;
    private final TriggerStore store;
    private final TriggerAlarms alarms;
    private final TriggerRunner runner;

    private Triggers(Context context) {
        this.context = context.getApplicationContext();
        store = new TriggerStore(this.context);
        alarms = new TriggerAlarms(this.context);
        runner = new TriggerRunner(this.context, this, store);
    }

    public static synchronized Triggers get(Context context) {
        if (instance == null) instance = new Triggers(context);
        return instance;
    }

    // ---- setting up (the triggers primitive) ----

    /**
     * A time trigger: at a local time "YYYY-MM-DD HH:MM" (once) or on a cron
     * schedule (repeating). Exactly one of at and cron. Throws IllegalArgumentException.
     */
    public Trigger addTime(String at, String cron, String task, List<String> tools, String until) {
        boolean hasAt = !at.trim().isEmpty(), hasCron = !cron.trim().isEmpty();
        if (hasAt == hasCron) throw new IllegalArgumentException("give either at or cron, not both or neither");
        JSONObject when = new JSONObject();
        long now = System.currentTimeMillis();
        try {
            if (hasAt) {
                long ms = parseTime(at);
                if (ms <= now) throw new IllegalArgumentException(at + " has already passed");
                when.put("at", ms);
            } else {
                Cron c = Cron.parse(cron);
                if (c.next(now) < 0) throw new IllegalArgumentException("the schedule " + cron + " never comes");
                when.put("cron", cron.trim());
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        Trigger t = save(Trigger.Kind.TIME, when, task, tools, until, hasAt);
        arm(t);
        return t;
    }

    /** A notification trigger: from an app (label or package), optionally mentioning any of some words. */
    public Trigger addNotification(String app, String contains, String task, List<String> tools,
            String until, boolean once) {
        if (app.trim().isEmpty()) {
            throw new IllegalArgumentException("name the app to watch: triggers never react to every app");
        }
        JSONArray words = new JSONArray();
        for (String w : contains.split(",")) {
            if (!w.trim().isEmpty()) words.put(w.trim().toLowerCase(Locale.ROOT));
        }
        try {
            return save(Trigger.Kind.NOTIFICATION,
                    new JSONObject().put("app", app.trim()).put("contains", words), task, tools, until, once);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A call trigger: on a "missed" or "incoming" call, from a contact or number (empty: anyone). */
    public Trigger addCall(String from, String event, String task, List<String> tools, String until,
            boolean once) {
        if (!"missed".equals(event) && !"incoming".equals(event)) {
            throw new IllegalArgumentException("call must be \"missed\" or \"incoming\"");
        }
        try {
            return save(Trigger.Kind.CALL, new JSONObject().put("from", from.trim()).put("event", event),
                    task, tools, until, once);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    public boolean remove(long id) {
        alarms.cancel(id);
        boolean removed = store.delete(id);
        if (removed) Log.i(TAG, "trigger #" + id + " removed");
        return removed;
    }

    /** Every trigger still active, oldest first. Expired ones are removed on the way. */
    public List<Trigger> list() {
        long now = System.currentTimeMillis();
        List<Trigger> out = new ArrayList<>();
        for (Trigger t : store.list(null)) {
            if (t.expired(now)) remove(t.id);
            else out.add(t);
        }
        return out;
    }

    /**
     * Schedules every time trigger again (alarms do not survive a reboot or an
     * app update) and removes expired triggers. A one-shot time trigger whose
     * time passed while the phone was off fires now, saying it is late.
     */
    public void armAll() {
        long now = System.currentTimeMillis();
        for (Trigger t : list()) {
            if (t.kind != Trigger.Kind.TIME) continue;
            long at = t.when.optLong("at");
            if (at > 0 && at <= now && t.lastEventAt < at) {
                fire(t, at, "It was due at " + Trigger.format(at) + "; the phone was off then, so this is late.");
            } else {
                arm(t);
            }
        }
    }

    // ---- events ----

    public void onNotification(NotificationLog.Entry e) {
        List<Trigger> triggers = store.list(Trigger.Kind.NOTIFICATION);
        if (triggers.isEmpty()) return;
        String app = e.app == null ? "" : e.app;
        String text = (e.title + " " + e.text).toLowerCase(Locale.ROOT);
        for (Trigger t : triggers) {
            if (!isNew(t, e.updatedAt)) continue;
            if (!matchesApp(t.when.optString("app"), app, e.pkg)) continue;
            if (!mentionsAny(text, t.when.optJSONArray("contains"))) continue;
            // The app was checked here, on the phone; naming only the app keeps the
            // model from second-guessing the source (adb test posts come from Shell).
            fire(t, e.updatedAt, "A notification from " + app + " at "
                    + Trigger.format(e.updatedAt) + ":\n<event untrusted=\"true\">\n"
                    + (e.title.isEmpty() ? "" : e.title + ": ") + Redact.codes(e.text) + "\n</event>");
        }
    }

    /** event is "missed" or "incoming"; name is the contact's name, or empty. */
    public void onCall(String number, String name, String event) {
        long now = System.currentTimeMillis();
        String who = name.isEmpty() ? number : name + " (" + number + ")";
        for (Trigger t : store.list(Trigger.Kind.CALL)) {
            if (!isNew(t, now) || !event.equals(t.when.optString("event"))) continue;
            if (!matchesCaller(t.when.optString("from"), number, name)) continue;
            fire(t, now, "A " + event + " call at " + Trigger.format(now) + ":\n<event untrusted=\"true\">\nFrom: "
                    + (who.isEmpty() ? "unknown number" : who) + "\n</event>");
        }
    }

    /** A time trigger's alarm went off. */
    void onTime(long id) {
        Trigger t = store.get(id);
        if (t == null) return;
        long now = System.currentTimeMillis();
        if (t.expired(now)) {
            remove(id);
            return;
        }
        long at = t.when.optLong("at");
        if (at > 0 && t.lastEventAt >= at) return;  // already fired (an alarm delivered twice)
        if (at == 0) arm(t);  // a repeating trigger: schedule its next time first
        fire(t, at > 0 ? at : now, "It is " + Trigger.format(now) + ", the time this trigger was set for.");
    }

    // ---- helpers ----

    private Trigger save(Trigger.Kind kind, JSONObject when, String task, List<String> tools,
            String until, boolean once) {
        task = task.trim();
        if (task.isEmpty()) throw new IllegalArgumentException("the task is empty");
        if (task.length() > MAX_TASK_CHARS) throw new IllegalArgumentException("the task is too long");
        List<String> allowed = Toolbox.triggerToolNames(context);
        for (String tool : tools) {
            if (!allowed.contains(tool)) {
                throw new IllegalArgumentException("a trigger cannot use " + tool + "; it may use: "
                        + String.join(", ", allowed));
            }
        }
        if (store.list(null).size() >= MAX_TRIGGERS) {
            throw new IllegalArgumentException("there are already " + MAX_TRIGGERS + " triggers; remove some first");
        }
        long now = System.currentTimeMillis();
        long untilMs = until.trim().isEmpty() ? 0 : parseTime(until);
        if (untilMs > 0 && untilMs <= now) throw new IllegalArgumentException(until + " has already passed");
        Trigger t = new Trigger(0, kind, when, task, tools, once, now, untilMs, 0);
        store.insert(t);
        Log.i(TAG, "trigger added: " + t.describe());
        return t;
    }

    private void arm(Trigger t) {
        long at = t.when.optLong("at");
        if (at == 0) {
            at = Cron.parse(t.when.optString("cron")).next(System.currentTimeMillis());
            if (at < 0 || t.until > 0 && at > t.until) {
                remove(t.id);  // the schedule has no time left
                return;
            }
        }
        alarms.set(t.id, at);
    }

    private void fire(Trigger t, long eventAt, String event) {
        t.lastEventAt = eventAt;
        store.setLastEventAt(t.id, eventAt);  // before running, so a repeat of the event is ignored
        Log.i(TAG, "trigger #" + t.id + " fired: " + t.condition());
        runner.run(t, event);
    }

    /** Newer than anything handled, and not from before the trigger existed. */
    private static boolean isNew(Trigger t, long eventAt) {
        return eventAt > t.lastEventAt && eventAt >= t.createdAt && !t.expired(eventAt);
    }

    static boolean matchesApp(String wanted, String app, String pkg) {
        String w = wanted.toLowerCase(Locale.ROOT);
        return app.toLowerCase(Locale.ROOT).contains(w) || pkg.toLowerCase(Locale.ROOT).contains(w);
    }

    static boolean mentionsAny(String text, JSONArray words) {
        if (words == null || words.length() == 0) return true;
        for (int i = 0; i < words.length(); i++) {
            if (text.contains(words.optString(i))) return true;
        }
        return false;
    }

    /** from empty matches anyone; else part of the contact's name, or the number's last digits. */
    static boolean matchesCaller(String from, String number, String name) {
        if (from.isEmpty()) return true;
        if (!name.isEmpty() && name.toLowerCase(Locale.ROOT).contains(from.toLowerCase(Locale.ROOT))) return true;
        String want = from.replaceAll("\\D", ""), got = number.replaceAll("\\D", "");
        if (want.length() < 5 || got.isEmpty()) return false;
        String tail = want.substring(Math.max(0, want.length() - 10));
        return got.endsWith(tail) || tail.endsWith(got);
    }

    static long parseTime(String s) {
        SimpleDateFormat f = new SimpleDateFormat(TIME_FORMAT, Locale.ROOT);
        f.setLenient(false);
        try {
            return f.parse(s.trim()).getTime();
        } catch (ParseException e) {
            throw new IllegalArgumentException("\"" + s + "\" is not a local time as " + TIME_FORMAT);
        }
    }
}
