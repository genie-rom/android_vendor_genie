package dev.agent.core;

import android.app.StatusBarManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.util.Log;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Genie's debug lock. Locked (every boot starts locked) is what the owner sees:
 * only the orb. Apps the agent operates stay under OrbCover, and there is no
 * notification shade and no navigation (gesture pill or buttons). Unlocked, from
 * the lock on the home screen, shows everything, for debugging: the apps, the
 * agent's step captions, the shade and navigation.
 *
 * The shade and navigation go through StatusBarManager.disable(), as in the setup
 * wizard. AgentCore runs as the system uid, which may call it. The disable flags
 * belong to this process and are dropped if it dies, so apply() runs whenever
 * the process starts (accessibility service, home screen).
 */
final class DebugLock {
    interface Listener { void onLockChanged(boolean locked); }

    private static final String TAG = "AgentCore";
    private static final String PREFS = "debug_lock";
    private static final String UNLOCKED_BOOT = "unlocked_boot";

    // StatusBarManager flags (hidden), values checked against the device's framework.
    private static final int DISABLE_EXPAND = 0x00010000;
    private static final int DISABLE_HOME = 0x00200000;
    private static final int DISABLE_BACK = 0x00400000;
    private static final int DISABLE_RECENT = 0x01000000;
    private static final int DISABLE_SEARCH = 0x02000000;
    private static final int DISABLE2_QUICK_SETTINGS = 1;
    private static final int DISABLE2_NOTIFICATION_SHADE = 1 << 2;

    private static final int LOCKED_FLAGS =
            DISABLE_EXPAND | DISABLE_HOME | DISABLE_BACK | DISABLE_RECENT | DISABLE_SEARCH;
    private static final int LOCKED_FLAGS2 = DISABLE2_QUICK_SETTINGS | DISABLE2_NOTIFICATION_SHADE;

    private static final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    private DebugLock() {}

    /** Unlocking lasts until the next boot, even if this process restarts meanwhile. */
    static boolean isLocked(Context context) {
        return prefs(context).getInt(UNLOCKED_BOOT, -1) != bootCount(context);
    }

    static void setLocked(Context context, boolean locked) {
        prefs(context).edit().putInt(UNLOCKED_BOOT, locked ? -1 : bootCount(context)).apply();
        apply(context);
        for (Listener l : listeners) l.onLockChanged(locked);
    }

    /** Applies the current state to the status bar and navigation. */
    static void apply(Context context) {
        boolean locked = isLocked(context);
        // The application context's StatusBarManager keeps one token for the
        // process, so a later apply() replaces the earlier flags.
        StatusBarManager sbm = context.getApplicationContext().getSystemService(StatusBarManager.class);
        if (sbm == null) return;
        try {
            sbm.disable(locked ? LOCKED_FLAGS : 0);
            sbm.disable2(locked ? LOCKED_FLAGS2 : 0);
            Log.i(TAG, "debug lock " + (locked ? "locked" : "unlocked"));
        } catch (SecurityException e) {
            Log.w(TAG, "debug lock: cannot set status bar flags", e);
        }
    }

    static void addListener(Listener l) { listeners.add(l); }

    static void removeListener(Listener l) { listeners.remove(l); }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static int bootCount(Context context) {
        return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, 0);
    }
}
