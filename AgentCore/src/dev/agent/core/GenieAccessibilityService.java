package dev.agent.core;

import android.accessibilityservice.AccessibilityService;
import android.os.SystemClock;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;

/**
 * Genie's eyes and hands: reads every app's UI tree and performs actions on it.
 * Enabled automatically by AgentSetup; the agent loop reaches it through get().
 */
public class GenieAccessibilityService extends AccessibilityService {
    private static final String TAG = "AgentCore";
    private static volatile GenieAccessibilityService instance;

    private volatile long lastEventMs;
    private StatusOverlay overlay;

    /** The connected service, or null if accessibility is off. */
    static GenieAccessibilityService get() { return instance; }

    @Override
    protected void onServiceConnected() {
        instance = this;
        overlay = new StatusOverlay(this);
        Log.i(TAG, "accessibility service connected");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        CharSequence pkg = event.getPackageName();
        if (pkg != null && getPackageName().contentEquals(pkg)) return;  // ignore our own overlay
        lastEventMs = SystemClock.uptimeMillis();
    }

    @Override
    public void onInterrupt() {}

    @Override
    public void onDestroy() {
        if (overlay != null) overlay.hide();
        instance = null;
        super.onDestroy();
    }

    StatusOverlay overlay() { return overlay; }

    /**
     * Waits for the UI to settle after an action: at least 300 ms, then until no
     * window events for 350 ms, at most 2.5 s.
     */
    void settle() {
        long start = SystemClock.uptimeMillis();
        SystemClock.sleep(300);
        while (SystemClock.uptimeMillis() - start < 2500) {
            if (SystemClock.uptimeMillis() - lastEventMs >= 350) return;
            SystemClock.sleep(50);
        }
    }
}
