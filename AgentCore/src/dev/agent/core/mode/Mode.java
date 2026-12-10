/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.mode;

import android.app.StatusBarManager;
import android.app.role.RoleManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;

import dev.agent.core.HomeActivity;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Genie's two modes.
 *
 * AGENT (every boot, and again every time the screen goes off): the owner sees
 * only the orb. Genie's HomeActivity is home, apps the agent operates stay under
 * OrbCover, and there is no notification shade and no navigation.
 *
 * HAND (the slider on the orb screen): an ordinary phone for using with your
 * hands, to watch a film or in public. The launcher (Trebuchet) is home, and the
 * shade, navigation and the agent's step captions are back. Long-press power
 * still summons Genie. Turning the screen off returns to agent mode, so after
 * unlocking the owner always finds the orb.
 *
 * The shade and navigation go through StatusBarManager.disable(), whose flags
 * belong to this process and are dropped if it dies, so apply() runs whenever
 * the process starts. The home screen is the HOME role, which this class moves
 * between Genie and the launcher; AgentCore runs as the system uid, so it may.
 */
public final class Mode {
    public interface Listener { void onModeChanged(boolean hand); }

    private static final String TAG = "AgentCore";
    private static final String PREFS = "mode";
    private static final String HAND_BOOT = "hand_boot";  // boot count hand mode was set in, else -1
    private static final String LAUNCHER = "com.android.launcher3";  // Trebuchet
    private static final String FALLBACK_HOME = "com.android.settings";  // boot-time FallbackHome

    // StatusBarManager flags (hidden), values checked against the device's framework.
    private static final int DISABLE_EXPAND = 0x00010000;
    private static final int DISABLE_HOME = 0x00200000;
    private static final int DISABLE_BACK = 0x00400000;
    private static final int DISABLE_RECENT = 0x01000000;
    private static final int DISABLE_SEARCH = 0x02000000;
    private static final int DISABLE2_QUICK_SETTINGS = 1;
    private static final int DISABLE2_NOTIFICATION_SHADE = 1 << 2;
    private static final int AGENT_FLAGS =
            DISABLE_EXPAND | DISABLE_HOME | DISABLE_BACK | DISABLE_RECENT | DISABLE_SEARCH;
    private static final int AGENT_FLAGS2 = DISABLE2_QUICK_SETTINGS | DISABLE2_NOTIFICATION_SHADE;

    /** When setHome opens the new home screen. */
    private enum Show { ALWAYS, IF_CHANGED, NEVER }

    private static final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    private Mode() {}

    /** Hand mode lasts until the screen goes off or the phone reboots, even across process restarts. */
    public static boolean isHand(Context context) {
        return prefs(context).getInt(HAND_BOOT, -1) == bootCount(context);
    }

    /**
     * Switches to hand mode. showHome: go to the launcher (from the orb screen);
     * false leaves the app in front where it is (from OrbCover, to reveal it).
     */
    public static void setHand(Context context, boolean showHome) {
        if (isHand(context)) {
            // Already in hand mode (the orb screen was opened anyway): just go to the launcher.
            String launcher = showHome ? handLauncher(context) : null;
            if (launcher != null) goHome(context, launcher);
            return;
        }
        prefs(context).edit().putInt(HAND_BOOT, bootCount(context)).apply();
        Log.i(TAG, "hand mode");
        applyStatusBar(context);
        String launcher = handLauncher(context);
        if (launcher == null) {
            Log.w(TAG, "hand mode: no launcher installed; the orb stays home");
        } else {
            setHome(context, launcher, showHome ? Show.ALWAYS : Show.NEVER);
        }
        notifyListeners(true);
    }

    /** Switches to agent mode and shows the orb. */
    public static void setAgent(Context context) {
        if (!isHand(context)) return;
        prefs(context).edit().putInt(HAND_BOOT, -1).apply();
        Log.i(TAG, "agent mode");
        applyStatusBar(context);
        setHome(context, context.getPackageName(), Show.NEVER);
        // Straight to the orb, so after unlocking the owner finds it, not the last app.
        showOrb(context);
        notifyListeners(false);
    }

    /**
     * The owner asked for agent mode (the tile or the app icon): switch to it,
     * or if already there, just show the orb.
     */
    public static void showAgent(Context context) {
        if (isHand(context)) setAgent(context);
        else showOrb(context);
    }

    /** The screen went off: back to agent mode for the next unlock. */
    public static void onScreenOff(Context context) { setAgent(context); }

    /** Applies the current mode's status bar flags. Run whenever the process starts. */
    public static void apply(Context context) { applyStatusBar(context); }

    /**
     * Makes the HOME role match the mode (Genie in agent mode, the launcher in
     * hand mode). Run once setup has finished. If Genie only now became home
     * (first boot after setup), the orb is shown right away.
     */
    public static void syncHome(Context context) {
        if (isHand(context)) {
            String launcher = handLauncher(context);
            if (launcher != null) setHome(context, launcher, Show.NEVER);
        } else {
            setHome(context, context.getPackageName(), Show.IF_CHANGED);
        }
    }

    public static void addListener(Listener l) { listeners.add(l); }

    public static void removeListener(Listener l) { listeners.remove(l); }

    // ---- internals ----

    private static void applyStatusBar(Context context) {
        boolean hand = isHand(context);
        // The application context's StatusBarManager keeps one token for the
        // process, so a later call replaces the earlier flags.
        StatusBarManager sbm = context.getApplicationContext().getSystemService(StatusBarManager.class);
        if (sbm == null) return;
        try {
            sbm.disable(hand ? 0 : AGENT_FLAGS);
            sbm.disable2(hand ? 0 : AGENT_FLAGS2);
        } catch (SecurityException e) {
            Log.w(TAG, "mode: cannot set status bar flags", e);
        }
    }

    /** Gives the HOME role to pkg if it does not hold it yet. */
    private static void setHome(Context context, String pkg, Show show) {
        RoleManager roles = context.getSystemService(RoleManager.class);
        if (roles == null) return;
        if (roles.getRoleHolders(RoleManager.ROLE_HOME).contains(pkg)) {
            if (show == Show.ALWAYS) goHome(context, pkg);
            return;
        }
        roles.addRoleHolderAsUser(RoleManager.ROLE_HOME, pkg, 0, Process.myUserHandle(),
                context.getMainExecutor(), ok -> {
                    Log.i(TAG, "home role to " + pkg + (ok ? "" : " FAILED"));
                    if (ok && show != Show.NEVER) goHome(context, pkg);
                });
    }

    /** Opens pkg's home screen, by package, so no other HOME activity can answer. */
    private static void goHome(Context context, String pkg) {
        context.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private static void showOrb(Context context) {
        context.startActivity(new Intent(context, HomeActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /** The home app for hand mode: Trebuchet if installed, else any other launcher. */
    private static String handLauncher(Context context) {
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        List<ResolveInfo> all = context.getPackageManager().queryIntentActivities(home, 0);
        String other = null;
        for (ResolveInfo ri : all) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(LAUNCHER)) return pkg;
            if (!pkg.equals(context.getPackageName()) && !pkg.equals(FALLBACK_HOME) && other == null) {
                other = pkg;
            }
        }
        return other;
    }

    private static void notifyListeners(boolean hand) {
        for (Listener l : listeners) l.onModeChanged(hand);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static int bootCount(Context context) {
        return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, 0);
    }
}
