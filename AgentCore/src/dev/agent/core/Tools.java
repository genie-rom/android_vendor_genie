package dev.agent.core;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** The agent's tools. M3 has one: YouTube search via a URL intent (Tier 1). */
final class Tools {
    static final String YOUTUBE_SEARCH = "youtube_search";

    private Tools() {}

    static JSONArray definitions() throws JSONException {
        JSONObject query = new JSONObject()
                .put("type", "string")
                .put("description", "What to search for on YouTube, in the user's words.");
        JSONObject params = new JSONObject()
                .put("type", "object")
                .put("properties", new JSONObject().put("query", query))
                .put("required", new JSONArray().put("query"))
                .put("additionalProperties", false);
        JSONObject youtube = new JSONObject()
                .put("type", "function")
                .put("name", YOUTUBE_SEARCH)
                .put("description", "Open YouTube search results for a query.")
                .put("parameters", params)
                .put("strict", true);
        return new JSONArray().put(youtube);
    }

    /** Runs a tool call. Returns a short line describing what happened. */
    static String run(Context context, String name, JSONObject args) {
        if (YOUTUBE_SEARCH.equals(name)) {
            String q = args.optString("query", "").trim();
            if (q.isEmpty()) return "No search query given.";
            Intent i = new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q)));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                context.startActivity(i);
                return "Searching YouTube for \"" + q + "\"";
            } catch (ActivityNotFoundException e) {
                return "Nothing can open YouTube links.";
            }
        }
        return "Unknown tool: " + name;
    }
}
