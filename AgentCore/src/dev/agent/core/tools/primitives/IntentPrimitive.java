/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.tools.primitives;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import dev.agent.core.tools.Primitive;

import org.json.JSONObject;

import java.util.Iterator;

/**
 * Starts an activity from an intent (Tier 1: skip the UI). Fields:
 *   action   intent action, e.g. android.intent.action.VIEW
 *   data     optional URI
 *   package  optional package to send it to
 *   extras   optional object; strings, booleans, ints and longs keep their type
 */
public final class IntentPrimitive implements Primitive {
    private final Context context;

    public IntentPrimitive(Context context) { this.context = context; }

    @Override
    public String run(JSONObject call) {
        Intent i = new Intent(call.optString("action", Intent.ACTION_VIEW));
        String data = call.optString("data");
        if (!data.isEmpty()) i.setData(Uri.parse(data));
        String pkg = call.optString("package");
        if (!pkg.isEmpty()) i.setPackage(pkg);
        JSONObject extras = call.optJSONObject("extras");
        for (Iterator<String> it = extras == null ? null : extras.keys(); it != null && it.hasNext(); ) {
            String k = it.next();
            Object v = extras.opt(k);
            if (v instanceof Boolean) i.putExtra(k, (Boolean) v);
            else if (v instanceof Integer) i.putExtra(k, (Integer) v);
            else if (v instanceof Long) i.putExtra(k, (Long) v);
            else i.putExtra(k, String.valueOf(v));
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(i);
        } catch (ActivityNotFoundException e) {
            return "ERROR: no app can handle " + i.getAction() + (data.isEmpty() ? "" : " " + data) + ".";
        }
        return "Started " + i.getAction() + (data.isEmpty() ? "" : " " + data) + ".";
    }
}
