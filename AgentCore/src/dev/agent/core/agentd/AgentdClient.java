/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.agentd;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Talks to agentd, Genie's root daemon, over /dev/socket/agentd.
 *
 * Protocol: one JSON-RPC 2.0 request per line, one response per line. Each call
 * opens its own connection, so the voice model and the task agent never wait on
 * each other. agentd accepts only the system uid (AgentCore) and root.
 *
 * Methods: ping -> {version}; exec {argv, timeout_ms} -> {exit, stdout, stderr, timed_out}.
 */
public final class AgentdClient {
    private static final String SOCKET = "agentd";  // init creates /dev/socket/agentd
    private static final int SLACK_MS = 2000;        // on top of a command's own timeout
    private static final AtomicInteger ids = new AtomicInteger();

    private AgentdClient() {}

    public static JSONObject ping() throws IOException {
        return call("ping", new JSONObject(), SLACK_MS);
    }

    /** Runs a program on agentd's allowlist as root. */
    public static JSONObject exec(List<String> argv, int timeoutMs) throws IOException {
        try {
            JSONObject params = new JSONObject()
                    .put("argv", new JSONArray(argv))
                    .put("timeout_ms", timeoutMs);
            return call("exec", params, timeoutMs + SLACK_MS);
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    private static JSONObject call(String method, JSONObject params, int timeoutMs) throws IOException {
        int id = ids.incrementAndGet();
        try (LocalSocket s = new LocalSocket()) {
            try {
                s.connect(new LocalSocketAddress(SOCKET, LocalSocketAddress.Namespace.RESERVED));
            } catch (IOException e) {
                throw new IOException("agentd is not reachable (" + e.getMessage() + ")", e);
            }
            s.setSoTimeout(timeoutMs);
            JSONObject req = new JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", id)
                    .put("method", method)
                    .put("params", params);
            OutputStream out = s.getOutputStream();
            out.write((req + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();

            BufferedReader in = new BufferedReader(
                    new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            String line = in.readLine();
            if (line == null) throw new IOException("agentd closed the connection");
            JSONObject res = new JSONObject(line);
            JSONObject err = res.optJSONObject("error");
            if (err != null) throw new IOException("agentd: " + err.optString("message"));
            return res.getJSONObject("result");
        } catch (JSONException e) {
            throw new IOException("agentd sent a bad reply", e);
        }
    }
}
