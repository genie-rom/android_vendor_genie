/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Minimal OpenAI client: transcription and one Responses API turn with tools. */
final class OpenAi {
    private static final String BASE = "https://api.openai.com/v1";
    private static final int TIMEOUT_MS = 60_000;

    static final class ApiException extends IOException {
        ApiException(String msg) { super(msg); }
    }

    /** One model turn: either a tool call or a text reply. */
    static final class Turn {
        final String toolName;      // null when the model replied with text
        final JSONObject toolArgs;
        final String text;
        Turn(String toolName, JSONObject toolArgs, String text) {
            this.toolName = toolName; this.toolArgs = toolArgs; this.text = text;
        }
    }

    private final AgentConfig config;

    OpenAi(AgentConfig config) { this.config = config; }

    /** POST /audio/transcriptions with a WAV file. Returns the transcript. */
    String transcribe(byte[] wav) throws IOException, JSONException {
        String boundary = "agent-" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeField(body, boundary, "model", config.sttModel());
        String head = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\n"
                + "Content-Type: audio/wav\r\n\r\n";
        body.write(head.getBytes(StandardCharsets.UTF_8));
        body.write(wav);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        JSONObject res = post("/audio/transcriptions",
                "multipart/form-data; boundary=" + boundary, body.toByteArray());
        return res.optString("text", "").trim();
    }

    /** POST /responses with the user's words and the tool list. */
    Turn respond(String instructions, String userText, JSONArray tools)
            throws IOException, JSONException {
        JSONObject req = new JSONObject()
                .put("model", config.llmModel())
                .put("instructions", instructions)
                .put("input", userText)
                .put("tools", tools)
                .put("store", false);
        String effort = config.reasoningEffort();
        if (!effort.isEmpty()) req.put("reasoning", new JSONObject().put("effort", effort));

        JSONObject res = post("/responses", "application/json",
                req.toString().getBytes(StandardCharsets.UTF_8));

        JSONArray output = res.optJSONArray("output");
        StringBuilder text = new StringBuilder();
        for (int i = 0; output != null && i < output.length(); i++) {
            JSONObject item = output.getJSONObject(i);
            String type = item.optString("type");
            if ("function_call".equals(type)) {
                return new Turn(item.getString("name"),
                        new JSONObject(item.optString("arguments", "{}")), null);
            }
            if ("message".equals(type)) {
                JSONArray content = item.optJSONArray("content");
                for (int j = 0; content != null && j < content.length(); j++) {
                    JSONObject c = content.getJSONObject(j);
                    if ("output_text".equals(c.optString("type"))) text.append(c.optString("text"));
                }
            }
        }
        return new Turn(null, null, text.toString().trim());
    }

    /**
     * GET /models/{id}. Returns null when the key works and the model exists,
     * otherwise the error message (bad key, unknown model, network).
     */
    String checkModel(String model) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(BASE + "/models/" + model).openConnection();
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setRequestProperty("Authorization", "Bearer " + config.apiKey());
            int code = c.getResponseCode();
            if (code < 400) return null;
            return "HTTP " + code + ": " + errorMessage(readAll(c.getErrorStream()));
        } catch (IOException e) {
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /**
     * One Responses API turn over a running conversation (stateless: store=false,
     * reasoning carried as encrypted content). One tool call per turn.
     */
    JSONObject createResponse(String instructions, JSONArray input, JSONArray tools)
            throws IOException, JSONException {
        JSONObject req = new JSONObject()
                .put("model", config.llmModel())
                .put("instructions", instructions)
                .put("input", input)
                .put("tools", tools)
                .put("parallel_tool_calls", false)
                .put("store", false);
        String effort = config.reasoningEffort();
        if (!effort.isEmpty()) {
            req.put("reasoning", new JSONObject().put("effort", effort));
            req.put("include", new JSONArray().put("reasoning.encrypted_content"));
        }
        return post("/responses", "application/json", req.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** Concatenated output_text of a message item. */
    static String outputText(JSONObject message) {
        StringBuilder sb = new StringBuilder();
        JSONArray content = message.optJSONArray("content");
        for (int j = 0; content != null && j < content.length(); j++) {
            JSONObject c = content.optJSONObject(j);
            if (c != null && "output_text".equals(c.optString("type"))) sb.append(c.optString("text"));
        }
        return sb.toString();
    }

    private JSONObject post(String path, String contentType, byte[] body)
            throws IOException, JSONException {
        HttpURLConnection c = (HttpURLConnection) new URL(BASE + path).openConnection();
        try {
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Authorization", "Bearer " + config.apiKey());
            c.setRequestProperty("Content-Type", contentType);
            c.setFixedLengthStreamingMode(body.length);
            try (OutputStream out = c.getOutputStream()) { out.write(body); }

            int code = c.getResponseCode();
            String resp = readAll(code >= 400 ? c.getErrorStream() : c.getInputStream());
            if (code >= 400) throw new ApiException("HTTP " + code + " on " + path + ": " + errorMessage(resp));
            return new JSONObject(resp);
        } finally {
            c.disconnect();
        }
    }

    private static String errorMessage(String resp) {
        try {
            return new JSONObject(resp).getJSONObject("error").optString("message", resp);
        } catch (JSONException e) {
            return resp.length() > 300 ? resp.substring(0, 300) : resp;
        }
    }

    private static void writeField(ByteArrayOutputStream out, String boundary, String name, String value)
            throws IOException {
        String part = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n"
                + value + "\r\n";
        out.write(part.getBytes(StandardCharsets.UTF_8));
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream s = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = s.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }
}
