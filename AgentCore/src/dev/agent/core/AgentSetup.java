/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core;

import android.app.NotificationManager;
import android.app.role.RoleManager;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;

import dev.agent.core.mode.AgentModeTile;
import dev.agent.core.mode.Mode;
import dev.agent.core.notifications.NotificationListener;

/**
 * Genie's own setup, with no user toggles: long-press power opens the agent
 * (assistant role, long-press behaviour "assistant"), the accessibility service
 * and notification listener are on, and home matches the mode (Mode). Runs at
 * boot, after updates and when home starts, but only once the setup wizard has
 * finished.
 */
final class AgentSetup {
    private static final String TAG = "AgentCore";

    // Settings.Global.POWER_BUTTON_LONG_PRESS and PhoneWindowManager's
    // LONG_PRESS_POWER_ASSISTANT. The setting overrides config_longPressOnPowerBehavior.
    private static final String POWER_BUTTON_LONG_PRESS = "power_button_long_press";
    private static final int LONG_PRESS_POWER_ASSISTANT = 5;

    // Settings.Secure.USER_SETUP_COMPLETE (hidden): 1 once the setup wizard has finished.
    private static final String USER_SETUP_COMPLETE = "user_setup_complete";

    private AgentSetup() {}

    /** Turns on Genie's accessibility service. No user toggle, by design. */
    static void enableAccessibility(Context context) {
        ContentResolver cr = context.getContentResolver();
        String me = new ComponentName(context, GenieAccessibilityService.class).flattenToString();
        String list = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (list == null) list = "";
        boolean present = false;
        for (String s : list.split(":")) if (s.equalsIgnoreCase(me)) present = true;
        if (!present) {
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    list.isEmpty() ? me : list + ":" + me);
            Log.i(TAG, "accessibility service enabled");
        }
        Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1);
    }

    /** Grants Genie's notification listener its access (get_notifications). No user toggle. */
    static void enableNotificationListener(Context context) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        ComponentName me = new ComponentName(context, NotificationListener.class);
        if (nm == null || nm.isNotificationListenerAccessGranted(me)) return;
        nm.setNotificationListenerAccessGranted(me, true);
        Log.i(TAG, "notification listener enabled");
    }

    /**
     * Wait for the setup wizard: changing roles, accessibility or the home screen
     * while it runs breaks its flow (claiming HOME launches home, which lands on a
     * setup wizard). HomeActivity calls ensure() again once setup is done.
     */
    private static boolean setupComplete(Context context) {
        return Settings.Secure.getInt(context.getContentResolver(), USER_SETUP_COMPLETE, 0) == 1;
    }

    static void ensure(Context context) {
        if (!setupComplete(context)) {
            Log.i(TAG, "setup wizard still running; agent setup waits for home");
            return;
        }
        // Set only when unset, so a later choice in Settings is respected.
        if (Settings.Global.getString(context.getContentResolver(), POWER_BUTTON_LONG_PRESS) == null) {
            Settings.Global.putInt(context.getContentResolver(), POWER_BUTTON_LONG_PRESS,
                    LONG_PRESS_POWER_ASSISTANT);
            Log.i(TAG, "long-press power set to assistant");
        }

        enableAccessibility(context);
        enableNotificationListener(context);

        RoleManager roles = context.getSystemService(RoleManager.class);
        if (roles == null) return;
        if (!roles.isRoleHeld(RoleManager.ROLE_ASSISTANT)) {
            roles.addRoleHolderAsUser(RoleManager.ROLE_ASSISTANT, context.getPackageName(), 0,
                    Process.myUserHandle(), context.getMainExecutor(),
                    ok -> Log.i(TAG, "assistant role " + (ok ? "taken" : "NOT taken")));
        }
        // Home is Genie's orb in agent mode and the launcher in hand mode.
        Mode.syncHome(context);
        // The way back from hand mode, in the shade.
        AgentModeTile.addToShadeOnce(context);
    }
}
