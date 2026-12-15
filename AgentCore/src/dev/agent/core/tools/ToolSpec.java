/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.tools;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;

/**
 * One tool from assets/tools.json. Fields of an entry:
 *
 *   name         what the model calls
 *   description  what the model reads to pick it
 *   params       name -> {type, description, enum?}; all required (strict schemas)
 *   for          who sees it: "task" (the agent loop), "voice" (the Realtime model),
 *                "trigger" (a trigger acting unattended; only tools safe with nobody
 *                at the phone, never screen tools)
 *   risk         "read", "act" or "confirm"; anything else counts as "confirm"
 *   run          the primitive call: "use" names the primitive, other fields are
 *                its inputs, with {placeholders} for arguments (see Template)
 *   says         optional reply for the model when the call succeeds
 *   then         optional "screen": also return the new screen (task loop only)
 *   context      optional label: the tool runs when a session starts and its
 *                output goes into the instructions as "<label>: <output>"
 */
final class ToolSpec {
    enum Risk { READ, ACT, CONFIRM }

    final String name;
    final String description;
    final JSONObject schema;
    final Set<Toolbox.Audience> audiences;
    final Risk risk;
    final JSONObject run;
    final String says;
    final boolean thenScreen;
    final String context;

    private ToolSpec(JSONObject o) throws JSONException {
        name = o.getString("name");
        description = o.getString("description");
        JSONObject params = o.optJSONObject("params");
        schema = Schema.strict(params == null ? new JSONObject() : params);
        audiences = audiences(o.optJSONArray("for"));
        risk = risk(o.optString("risk"));
        run = o.getJSONObject("run");
        says = o.has("says") ? o.getString("says") : null;
        thenScreen = "screen".equals(o.optString("then"));
        context = o.has("context") ? o.getString("context") : null;
    }

    /** Parses and checks one entry. Throws with a reason if it is unusable. */
    static ToolSpec parse(JSONObject o) throws JSONException {
        ToolSpec t = new ToolSpec(o);
        if (!t.name.matches("[a-z][a-z0-9_]*")) throw new JSONException("bad name " + t.name);
        if (t.run.optString("use").isEmpty()) throw new JSONException(t.name + ": run has no \"use\"");
        if (t.audiences.isEmpty()) throw new JSONException(t.name + ": \"for\" names nobody");

        Set<String> declared = new HashSet<>();
        JSONObject props = t.schema.getJSONObject("properties");
        for (Iterator<String> it = props.keys(); it.hasNext(); ) declared.add(it.next());
        Set<String> used = new HashSet<>();
        Template.names(t.run, used);
        if (t.says != null) Template.names(t.says, used);
        used.removeAll(declared);
        if (!used.isEmpty()) throw new JSONException(t.name + ": undeclared params " + used);
        if (t.context != null && !declared.isEmpty()) {
            throw new JSONException(t.name + ": a context tool takes no params");
        }
        return t;
    }

    String use() { return run.optString("use"); }

    JSONObject definition(boolean strict) throws JSONException {
        return Schema.function(name, description, schema, strict);
    }

    private static Set<Toolbox.Audience> audiences(JSONArray a) {
        Set<Toolbox.Audience> s = EnumSet.noneOf(Toolbox.Audience.class);
        for (int i = 0; a != null && i < a.length(); i++) {
            String v = a.optString(i).toUpperCase(Locale.ROOT);
            for (Toolbox.Audience au : Toolbox.Audience.values()) if (au.name().equals(v)) s.add(au);
        }
        return s;
    }

    /** Unknown or missing risk is treated as needing confirmation: deny by default. */
    private static Risk risk(String v) {
        switch (v) {
            case "read": return Risk.READ;
            case "act": return Risk.ACT;
            default: return Risk.CONFIRM;
        }
    }
}
