package dev.agent.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** One agent tool: what the model sees (name, description, schema) and what runs. */
abstract class Tool {
    final String name;
    final String description;
    final JSONObject params;

    Tool(String name, String description, JSONObject params) {
        this.name = name;
        this.description = description;
        this.params = params;
    }

    /** Runs the tool. The result starts with a one-line summary. */
    abstract String run(JSONObject args) throws Exception;

    JSONObject definition() throws JSONException {
        return new JSONObject()
                .put("type", "function")
                .put("name", name)
                .put("description", description)
                .put("parameters", params)
                .put("strict", true);
    }

    // Schema helpers. Strict mode: every property required, no extras.
    static JSONObject schema(Object... nameTypeDesc) throws JSONException {
        JSONObject props = new JSONObject();
        JSONArray req = new JSONArray();
        for (int i = 0; i < nameTypeDesc.length; i += 3) {
            JSONObject p = new JSONObject().put("type", nameTypeDesc[i + 1])
                    .put("description", nameTypeDesc[i + 2]);
            props.put((String) nameTypeDesc[i], p);
            req.put(nameTypeDesc[i]);
        }
        return new JSONObject().put("type", "object").put("properties", props)
                .put("required", req).put("additionalProperties", false);
    }

    static JSONObject enumProp(JSONObject schema, String prop, String... values) throws JSONException {
        JSONArray e = new JSONArray();
        for (String v : values) e.put(v);
        schema.getJSONObject("properties").getJSONObject(prop).put("enum", e);
        return schema;
    }
}
