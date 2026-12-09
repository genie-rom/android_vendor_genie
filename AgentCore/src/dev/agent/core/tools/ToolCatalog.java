/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.tools;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Every tool Genie has, read once from assets/tools.json. Adding a tool built from
 * an existing primitive means adding an entry there; no Java changes.
 * Broken entries are logged and left out, so one typo cannot take the agent down.
 */
final class ToolCatalog {
    private static final String TAG = "AgentCore";
    private static final String FILE = "tools.json";
    private static List<ToolSpec> tools;

    private ToolCatalog() {}

    static synchronized List<ToolSpec> get(Context context) {
        if (tools == null) tools = Collections.unmodifiableList(load(context));
        return tools;
    }

    private static List<ToolSpec> load(Context context) {
        List<ToolSpec> out = new ArrayList<>();
        try (InputStream in = context.getAssets().open(FILE)) {
            JSONArray entries = new JSONObject(readAll(in)).getJSONArray("tools");
            Set<String> names = new HashSet<>();
            for (int i = 0; i < entries.length(); i++) {
                JSONObject e = entries.getJSONObject(i);
                try {
                    ToolSpec t = ToolSpec.parse(e);
                    if (!names.add(t.name)) throw new Exception("duplicate name " + t.name);
                    out.add(t);
                } catch (Exception ex) {
                    Log.e(TAG, FILE + ": skipping entry " + i + " (" + e.optString("name") + "): "
                            + ex.getMessage());
                }
            }
        } catch (Exception e) {
            Log.e(TAG, FILE + " could not be read; no tools", e);
        }
        Log.i(TAG, FILE + ": " + out.size() + " tools");
        return out;
    }

    private static String readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
        return b.toString(StandardCharsets.UTF_8.name());
    }
}
