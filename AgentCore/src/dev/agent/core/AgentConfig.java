/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core;

import android.content.Context;
import android.content.SharedPreferences;

/** User-set configuration, kept in this app's private storage. */
final class AgentConfig {
    static final String DEFAULT_STT_MODEL = "gpt-transcribe";
    static final String DEFAULT_LLM_MODEL = "gpt-6.2-sol";
    static final String DEFAULT_REASONING_EFFORT = "low";
    static final String DEFAULT_REALTIME_MODEL = "gpt-realtime";
    static final String DEFAULT_VOICE = "marin";

    private static final String PREFS = "agent";
    private static final String KEY_API_KEY = "openai_api_key";
    private static final String KEY_STT_MODEL = "stt_model";
    private static final String KEY_LLM_MODEL = "llm_model";
    private static final String KEY_REASONING_EFFORT = "reasoning_effort";
    private static final String KEY_REALTIME_MODEL = "realtime_model";
    private static final String KEY_VOICE = "voice";
    private static final String KEY_SHOW_TRANSCRIPT = "show_transcript";

    private final SharedPreferences prefs;

    AgentConfig(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    String apiKey() { return prefs.getString(KEY_API_KEY, ""); }
    boolean hasApiKey() { return !apiKey().isEmpty(); }
    String sttModel() { return prefs.getString(KEY_STT_MODEL, DEFAULT_STT_MODEL); }
    String llmModel() { return prefs.getString(KEY_LLM_MODEL, DEFAULT_LLM_MODEL); }
    /** Empty means: do not send a reasoning setting. */
    String reasoningEffort() { return prefs.getString(KEY_REASONING_EFFORT, DEFAULT_REASONING_EFFORT); }

    /** Realtime (speech-to-speech) model. Empty means: no live voice, transcribe and show text. */
    String realtimeModel() { return prefs.getString(KEY_REALTIME_MODEL, DEFAULT_REALTIME_MODEL); }
    String voice() { return prefs.getString(KEY_VOICE, DEFAULT_VOICE); }

    /**
     * Whether the bar at the top of the screen shows the conversation: what the
     * owner said, Genie's replies and "listening". Errors show either way.
     */
    boolean showTranscript() { return prefs.getBoolean(KEY_SHOW_TRANSCRIPT, true); }

    void setShowTranscript(boolean show) { prefs.edit().putBoolean(KEY_SHOW_TRANSCRIPT, show).apply(); }

    void saveVoice(String realtimeModel, String voice) {
        prefs.edit()
                .putString(KEY_REALTIME_MODEL, realtimeModel == null ? "" : realtimeModel.trim())
                .putString(KEY_VOICE, orDefault(voice, DEFAULT_VOICE))
                .apply();
    }

    void save(String apiKey, String sttModel, String llmModel, String reasoningEffort) {
        SharedPreferences.Editor e = prefs.edit();
        String key = normalizeKey(apiKey);
        if (!key.isEmpty()) e.putString(KEY_API_KEY, key);
        e.putString(KEY_STT_MODEL, orDefault(sttModel, DEFAULT_STT_MODEL));
        e.putString(KEY_LLM_MODEL, orDefault(llmModel, DEFAULT_LLM_MODEL));
        e.putString(KEY_REASONING_EFFORT, reasoningEffort == null ? "" : reasoningEffort.trim());
        e.apply();
    }

    void clearApiKey() { prefs.edit().remove(KEY_API_KEY).apply(); }

    /** Fixes stored keys pasted as a whole env line. Returns true if it changed. */
    boolean repairApiKey() {
        String saved = apiKey(), fixed = normalizeKey(saved);
        if (saved.equals(fixed)) return false;
        prefs.edit().putString(KEY_API_KEY, fixed).apply();
        return true;
    }

    /** "sk-...abcd" style hint, so the user can tell which key is saved. */
    String apiKeyHint() {
        String k = apiKey();
        if (k.isEmpty()) return "not set";
        String start = k.startsWith("sk-") ? "sk-" : "";
        String end = k.length() > 8 ? k.substring(k.length() - 4) : "";
        return start + "…" + end;
    }

    /** Accepts a bare key or a pasted env line like OPENAI_API_KEY="sk-...". */
    static String normalizeKey(String raw) {
        if (raw == null) return "";
        String k = raw.trim();
        if (k.startsWith("export ")) k = k.substring(7).trim();
        int eq = k.indexOf('=');
        if (eq > 0 && k.substring(0, eq).matches("[A-Za-z_][A-Za-z0-9_]*")) k = k.substring(eq + 1).trim();
        if (k.length() >= 2 && (k.startsWith("\"") && k.endsWith("\"") || k.startsWith("'") && k.endsWith("'"))) {
            k = k.substring(1, k.length() - 1).trim();
        }
        return k.replaceAll("\\s", "");
    }

    private static String orDefault(String v, String def) {
        return v == null || v.trim().isEmpty() ? def : v.trim();
    }
}
