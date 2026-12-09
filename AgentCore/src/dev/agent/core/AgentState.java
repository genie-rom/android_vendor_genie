/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * What the agent is doing right now, for the home screen's orb. Written from any
 * thread (assist turn, recorder, agent loop); listeners are called on the main thread.
 */
final class AgentState {
    /** Order matters: GenieOrbView indexes its palettes by ordinal. */
    enum Phase { IDLE, LISTENING, THINKING, WORKING, DONE, ERROR, SPEAKING }

    interface Listener { void onPhase(Phase phase); }

    private static final long RESULT_SHOWN_MS = 2500;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private static final Runnable toIdle = () -> apply(Phase.IDLE);

    private static volatile Phase phase = Phase.IDLE;
    private static volatile float level;

    private AgentState() {}

    static Phase phase() { return phase; }

    /** Mic loudness while listening, or Genie's voice while speaking, 0 to 1. */
    static float level() { return level; }

    static void level(float v) { level = Math.max(0f, Math.min(1f, v)); }

    /** DONE and ERROR fall back to IDLE on their own after a moment. */
    static void set(Phase p) { main.post(() -> apply(p)); }

    static void addListener(Listener l) { listeners.add(l); }

    static void removeListener(Listener l) { listeners.remove(l); }

    private static void apply(Phase p) {
        main.removeCallbacks(toIdle);
        if (p != Phase.LISTENING && p != Phase.SPEAKING) level = 0f;
        if (p == phase) return;
        phase = p;
        for (Listener l : listeners) l.onPhase(p);
        if (p == Phase.DONE || p == Phase.ERROR) main.postDelayed(toIdle, RESULT_SHOWN_MS);
    }
}
