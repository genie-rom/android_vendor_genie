/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.tools;

import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fills a tool's "run" and "says" templates with the model's arguments.
 *
 *   "{name}"          the argument; alone in a string it keeps its JSON type
 *   "{name|url}"      the argument, URL-encoded
 *   "{name?yes:no}"   "yes" if the boolean argument is true, else "no"
 *
 * Arguments are only ever substituted as values (a shell tool's argv elements,
 * an intent's fields), never parsed again, so they cannot inject commands.
 */
final class Template {
    private static final Pattern PLACEHOLDER =
            Pattern.compile("\\{([a-z_][a-z0-9_]*)(?:\\|(url)|\\?([^:}]*):([^}]*))?\\}");

    private Template() {}

    /** A copy of the template (string, object, array or plain value) with arguments filled in. */
    static Object fill(Object template, JSONObject args) throws JSONException {
        if (template instanceof String) return fillString((String) template, args);
        if (template instanceof JSONObject) {
            JSONObject in = (JSONObject) template, out = new JSONObject();
            for (Iterator<String> it = in.keys(); it.hasNext(); ) {
                String k = it.next();
                out.put(k, fill(in.get(k), args));
            }
            return out;
        }
        if (template instanceof JSONArray) {
            JSONArray in = (JSONArray) template, out = new JSONArray();
            for (int i = 0; i < in.length(); i++) out.put(fill(in.get(i), args));
            return out;
        }
        return template;
    }

    /** Adds every argument name the template refers to. */
    static void names(Object template, Set<String> into) throws JSONException {
        if (template instanceof String) {
            Matcher m = PLACEHOLDER.matcher((String) template);
            while (m.find()) into.add(m.group(1));
        } else if (template instanceof JSONObject) {
            JSONObject o = (JSONObject) template;
            for (Iterator<String> it = o.keys(); it.hasNext(); ) names(o.get(it.next()), into);
        } else if (template instanceof JSONArray) {
            JSONArray a = (JSONArray) template;
            for (int i = 0; i < a.length(); i++) names(a.get(i), into);
        }
    }

    private static Object fillString(String s, JSONObject args) {
        Matcher m = PLACEHOLDER.matcher(s);
        // A lone plain placeholder keeps the argument's type (number, boolean).
        if (m.matches() && m.group(2) == null && m.group(3) == null) {
            Object v = args.opt(m.group(1));
            return v == null ? "" : v;
        }
        m.reset();
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            Object v = args.opt(m.group(1));
            String text;
            if ("url".equals(m.group(2))) {
                text = Uri.encode(v == null ? "" : v.toString());
            } else if (m.group(3) != null) {
                text = Boolean.TRUE.equals(v) || "true".equals(String.valueOf(v)) ? m.group(3) : m.group(4);
            } else {
                text = v == null ? "" : v.toString();
            }
            m.appendReplacement(out, Matcher.quoteReplacement(text));
        }
        m.appendTail(out);
        return out.toString();
    }
}
