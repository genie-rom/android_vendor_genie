/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.SystemClock;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;

import dev.agent.core.mode.Mode;
import dev.agent.core.triggers.CallWatcher;

/**
 * Genie's eyes and hands: reads every app's UI tree and performs actions on it.
 * Enabled automatically by AgentSetup; the agent loop reaches it through get().
 */
public class GenieAccessibilityService extends AccessibilityService {
    private static final String TAG = "AgentCore";
    private static volatile GenieAccessibilityService instance;

    private volatile long lastEventMs;
    private StatusOverlay overlay;
    private OrbCover cover;
    private CallWatcher calls;

    // Screen off returns to agent mode; the lock screen coming and going changes
    // whether the orb cover may show.
    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) Mode.onScreenOff(context);
            if (cover != null) cover.refresh();
        }
    };

    /** The connected service, or null if accessibility is off. */
    public static GenieAccessibilityService get() { return instance; }

    @Override
    protected void onServiceConnected() {
        instance = this;
        overlay = new StatusOverlay(this);
        // Runs whenever this process starts; the status bar flags die with it.
        Mode.apply(this);
        cover = new OrbCover(this);
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(screen, f);
        cover.refresh();
        // Call triggers need the call state as long as Genie runs, as this service does.
        calls = CallWatcher.start(this);
        Log.i(TAG, "accessibility service connected");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        int type = event.getEventType();
        if (cover != null && (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || type == AccessibilityEvent.TYPE_WINDOWS_CHANGED)) {
            cover.refresh();
        }
        CharSequence pkg = event.getPackageName();
        if (pkg != null && getPackageName().contentEquals(pkg)) return;  // ignore our own overlay
        lastEventMs = SystemClock.uptimeMillis();
    }

    @Override
    public void onInterrupt() {}

    @Override
    public void onDestroy() {
        if (overlay != null) overlay.hide();
        if (cover != null) {
            cover.release();
            unregisterReceiver(screen);
        }
        if (calls != null) calls.stop(this);
        instance = null;
        super.onDestroy();
    }

    StatusOverlay overlay() { return overlay; }

    /**
     * Waits for the UI to settle after an action: at least 300 ms, then until no
     * window events for 350 ms, at most 2.5 s.
     */
    public void settle() {
        long start = SystemClock.uptimeMillis();
        SystemClock.sleep(300);
        while (SystemClock.uptimeMillis() - start < 2500) {
            if (SystemClock.uptimeMillis() - lastEventMs >= 350) return;
            SystemClock.sleep(50);
        }
    }
}
