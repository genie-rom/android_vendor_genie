/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.tools.primitives;

import dev.agent.core.agentd.AgentdClient;
import dev.agent.core.tools.Primitive;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Runs a command. Fields:
 *   argv        the command and its arguments; no shell, so arguments are never parsed
 *   as          "system" (default): here, as AgentCore's system uid;
 *               "root": in agentd, which runs only programs on its own allowlist
 *               (by absolute path)
 *   timeout_ms  optional, default 5000
 *
 * Or several commands, for a tool that gathers from more than one place:
 *   steps       [{label, argv, as, timeout_ms}, ...], run in order; the result is
 *               each label followed by its output. A step that fails is reported as
 *               unavailable, and the others still run.
 */
public final class ShellPrimitive implements Primitive {
    private static final int DEFAULT_TIMEOUT_MS = 5000;
    private static final int MAX_OUTPUT = 8000;

    @Override
    public String run(JSONObject call) throws Exception {
        JSONArray steps = call.optJSONArray("steps");
        return steps != null ? runSteps(steps) : runOne(call);
    }

    private static String runSteps(JSONArray steps) throws Exception {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < steps.length(); i++) {
            JSONObject step = steps.getJSONObject(i);
            String r;
            try {
                r = runOne(step);
            } catch (Exception e) {
                r = "ERROR: " + e.getMessage();
            }
            if (r.startsWith("ERROR")) r = "unavailable (" + r.replaceFirst("^ERROR:?\\s*", "") + ")";
            if (out.length() > 0) out.append("\n\n");
            out.append(step.optString("label", "Step " + (i + 1))).append(":\n").append(r);
        }
        return cap(out.toString());
    }

    private static String runOne(JSONObject call) throws Exception {
        JSONArray a = call.optJSONArray("argv");
        if (a == null || a.length() == 0) return "ERROR: shell needs argv.";
        List<String> argv = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) argv.add(a.getString(i));
        int timeoutMs = call.optInt("timeout_ms", DEFAULT_TIMEOUT_MS);

        return "root".equals(call.optString("as")) ? asRoot(argv, timeoutMs) : asSystem(argv, timeoutMs);
    }

    private static String asRoot(List<String> argv, int timeoutMs) throws Exception {
        JSONObject r = AgentdClient.exec(argv, timeoutMs);
        return result(r.optInt("exit", -1), r.optBoolean("timed_out"),
                r.optString("stdout"), r.optString("stderr"));
    }

    private static String asSystem(List<String> argv, int timeoutMs) throws Exception {
        Process p = new ProcessBuilder(argv).start();
        p.getOutputStream().close();
        // Small outputs only: read after exit. A command that fills the pipe times out.
        boolean done = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
        if (!done) p.destroyForcibly();
        return result(done ? p.exitValue() : -1, !done, read(p.getInputStream()), read(p.getErrorStream()));
    }

    private static String result(int exit, boolean timedOut, String out, String err) {
        if (timedOut) return "ERROR: the command timed out.";
        if (exit != 0) return "ERROR: exit " + exit + ": " + cap((err + out).trim());
        return cap(out.trim());
    }

    private static String read(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        for (int n; b.size() < MAX_OUTPUT && (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
        return b.toString(StandardCharsets.UTF_8.name());
    }

    private static String cap(String s) {
        return s.length() <= MAX_OUTPUT ? s : s.substring(0, MAX_OUTPUT) + "\n(output cut)";
    }
}
