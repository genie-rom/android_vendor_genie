/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.tools.primitives;

import android.content.ContentResolver;
import android.content.Context;
import android.provider.Settings;

import dev.agent.core.tools.Primitive;

import org.json.JSONObject;

/**
 * Reads or writes one Android setting. AgentCore runs as the system uid, so it
 * may write secure and global settings too. Fields:
 *   namespace  "system", "secure" or "global"
 *   key        the setting's name
 *   value      optional; when present the setting is written, else it is read
 */
public final class SettingsPrimitive implements Primitive {
    private final ContentResolver cr;

    public SettingsPrimitive(Context context) { this.cr = context.getContentResolver(); }

    @Override
    public String run(JSONObject call) {
        String ns = call.optString("namespace");
        String key = call.optString("key");
        if (key.isEmpty()) return "ERROR: settings needs a key.";
        boolean write = call.has("value");
        String value = call.optString("value");
        switch (ns) {
            case "system":
                if (write) Settings.System.putString(cr, key, value);
                else value = Settings.System.getString(cr, key);
                break;
            case "secure":
                if (write) Settings.Secure.putString(cr, key, value);
                else value = Settings.Secure.getString(cr, key);
                break;
            case "global":
                if (write) Settings.Global.putString(cr, key, value);
                else value = Settings.Global.getString(cr, key);
                break;
            default:
                return "ERROR: unknown settings namespace \"" + ns + "\".";
        }
        return write ? "Set " + key + " to " + value + "." : key + " = " + value;
    }
}
