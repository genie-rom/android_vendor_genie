/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.tools;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;

/** JSON schemas for tool parameters, in OpenAI's strict form. */
public final class Schema {
    private Schema() {}

    /**
     * A strict object schema: every property required, no extras.
     * Arguments come in threes: name, JSON type, description.
     */
    public static JSONObject of(Object... nameTypeDesc) throws JSONException {
        JSONObject props = new JSONObject();
        for (int i = 0; i < nameTypeDesc.length; i += 3) {
            props.put((String) nameTypeDesc[i], new JSONObject()
                    .put("type", nameTypeDesc[i + 1])
                    .put("description", nameTypeDesc[i + 2]));
        }
        return strict(props);
    }

    /** Wraps property schemas (name -> schema) into a strict object schema. */
    static JSONObject strict(JSONObject props) throws JSONException {
        JSONArray required = new JSONArray();
        for (Iterator<String> it = props.keys(); it.hasNext(); ) required.put(it.next());
        return new JSONObject()
                .put("type", "object")
                .put("properties", props)
                .put("required", required)
                .put("additionalProperties", false);
    }

    /** A function tool definition. Strict for the Responses API; the Realtime API takes no flag. */
    public static JSONObject function(String name, String description, JSONObject params,
            boolean strict) throws JSONException {
        JSONObject f = new JSONObject()
                .put("type", "function")
                .put("name", name)
                .put("description", description)
                .put("parameters", params);
        if (strict) f.put("strict", true);
        return f;
    }
}
