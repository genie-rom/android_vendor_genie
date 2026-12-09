/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.tools;

import android.content.Context;
import android.util.Log;

import dev.agent.core.GenieAccessibilityService;
import dev.agent.core.tools.primitives.CameraPrimitive;
import dev.agent.core.tools.primitives.IntentPrimitive;
import dev.agent.core.tools.primitives.NotificationsPrimitive;
import dev.agent.core.tools.primitives.ScreenPrimitive;
import dev.agent.core.tools.primitives.SettingsPrimitive;
import dev.agent.core.tools.primitives.ShellPrimitive;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The tools one model may use in one session or task: the catalog entries meant
 * for that model whose primitive is available here. Every call goes through
 * run(), which applies the risk rule, fills the template and runs the primitive.
 *
 * Results are for the model. Anything quoting apps or other people is wrapped in
 * an untrusted tag by the primitive that read it.
 */
public final class Toolbox {
    public enum Audience { TASK, VOICE }

    private static final String TAG = "AgentCore";

    private final Map<String, Primitive> primitives = new HashMap<>();
    private final Map<String, ToolSpec> tools = new LinkedHashMap<>();
    private final ScreenPrimitive screen;  // null when no accessibility service is given

    private Toolbox(Context context, Audience audience, GenieAccessibilityService svc) {
        primitives.put("shell", new ShellPrimitive());
        primitives.put("intent", new IntentPrimitive(context));
        primitives.put("settings", new SettingsPrimitive(context));
        primitives.put("camera", new CameraPrimitive(context));
        primitives.put("notifications", new NotificationsPrimitive(context));
        screen = svc == null ? null : new ScreenPrimitive(svc);
        if (screen != null) primitives.put("screen", screen);

        for (ToolSpec t : ToolCatalog.get(context)) {
            if (t.audiences.contains(audience) && primitives.containsKey(t.use())) tools.put(t.name, t);
        }
    }

    /** The task agent's tools: everything for "task", screen tools included. */
    public static Toolbox forTask(GenieAccessibilityService svc) {
        return new Toolbox(svc, Audience.TASK, svc);
    }

    /** The voice model's quick tools: no screen, nothing that needs the agent loop. */
    public static Toolbox forVoice(Context context) {
        return new Toolbox(context, Audience.VOICE, null);
    }

    /** Definitions for the model; strict for the Responses API, plain for Realtime. */
    public JSONArray definitions(boolean strict) throws JSONException {
        JSONArray a = new JSONArray();
        for (ToolSpec t : tools.values()) a.put(t.definition(strict));
        return a;
    }

    public boolean has(String name) { return tools.containsKey(name); }

    /**
     * Instruction lines from context tools, such as "Now: Wednesday 9 December...",
     * run fresh each time. Tools that fail are left out.
     */
    public String context() {
        StringBuilder b = new StringBuilder();
        for (ToolSpec t : tools.values()) {
            if (t.context == null) continue;
            String out = run(t.name, new JSONObject());
            if (isError(out)) {
                Log.w(TAG, "context tool " + t.name + ": " + out);
                continue;
            }
            b.append(t.context).append(": ").append(out.trim()).append('\n');
        }
        return b.toString();
    }

    /** Runs one tool call. Never throws; failures come back as "ERROR: ..." for the model. */
    public String run(String name, JSONObject args) {
        ToolSpec t = tools.get(name);
        if (t == null) return "ERROR: unknown tool " + name;
        if (t.risk == ToolSpec.Risk.CONFIRM) {
            // M5 routes these to a spoken confirmation; until then, dry-run.
            return "BLOCKED (dry-run): " + name + " needs the owner's confirmation, which is not "
                    + "built yet. Do not try another way. Tell the owner what you would do.";
        }
        try {
            JSONObject call = (JSONObject) Template.fill(t.run, args);
            String out = primitives.get(t.use()).run(call);
            if (!isError(out) && t.says != null) out = (String) Template.fill(t.says, args);
            if (!isError(out) && t.thenScreen && screen != null) out = screen.afterAction(out);
            return out;
        } catch (Exception e) {
            Log.w(TAG, "tool " + name + " failed", e);
            return "ERROR: " + name + " failed: " + e.getMessage();
        }
    }

    static boolean isError(String result) {
        return result.startsWith("ERROR") || result.startsWith("BLOCKED") || result.startsWith("REFUSED");
    }
}
