/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.tools.primitives;

import android.content.Context;

import dev.agent.core.tools.Primitive;
import dev.agent.core.triggers.Trigger;
import dev.agent.core.triggers.Triggers;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Sets up, lists and removes triggers (dev.agent.core.triggers). Ops:
 *   add     {kind: time|notification|call, task, tools, until, ...the kind's fields}
 *           time: at or cron; notification: app, contains, once; call: from, call, once
 *   list    {}
 *   remove  {id}
 */
public final class TriggersPrimitive implements Primitive {
    private final Context context;

    public TriggersPrimitive(Context context) { this.context = context; }

    @Override
    public String run(JSONObject call) {
        Triggers triggers = Triggers.get(context);
        try {
            switch (call.optString("op")) {
                case "add":
                    return added(add(triggers, call));
                case "list":
                    return list(triggers.list());
                case "remove": {
                    long id = call.optLong("id");
                    return triggers.remove(id) ? "Removed trigger #" + id + "."
                            : "ERROR: there is no trigger #" + id + ".";
                }
                default:
                    return "ERROR: triggers has no op \"" + call.optString("op") + "\"";
            }
        } catch (IllegalArgumentException e) {
            return "ERROR: " + e.getMessage();
        }
    }

    private static Trigger add(Triggers triggers, JSONObject c) {
        String task = c.optString("task"), until = c.optString("until");
        List<String> tools = strings(c.optJSONArray("tools"));
        switch (c.optString("kind")) {
            case "time":
                return triggers.addTime(c.optString("at"), c.optString("cron"), task, tools, until);
            case "notification":
                return triggers.addNotification(c.optString("app"), c.optString("contains"), task, tools,
                        until, c.optBoolean("once"));
            case "call":
                return triggers.addCall(c.optString("from"), c.optString("call"), task, tools, until,
                        c.optBoolean("once"));
            default:
                throw new IllegalArgumentException("unknown trigger kind \"" + c.optString("kind") + "\"");
        }
    }

    private static String added(Trigger t) {
        return "Trigger set up: " + t.describe() + ". Genie will act on it by itself, even when "
                + "nobody is talking to it, and tell the owner with a notification.";
    }

    private static String list(List<Trigger> all) {
        if (all.isEmpty()) return "No triggers are set up.";
        StringBuilder b = new StringBuilder(all.size() + " triggers:\n");
        for (Trigger t : all) b.append("- ").append(t.describe()).append('\n');
        return b.toString().trim();
    }

    private static List<String> strings(JSONArray a) {
        List<String> out = new ArrayList<>();
        for (int i = 0; a != null && i < a.length(); i++) {
            String s = a.optString(i).trim();
            if (!s.isEmpty() && !out.contains(s)) out.add(s);
        }
        return out;
    }
}
