package dev.agent.core;

import android.app.role.RoleManager;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;

/**
 * Makes long-press power open the agent: holds the assistant role and sets the
 * long-press power behaviour to "assistant". Runs at boot and after updates.
 */
final class AgentSetup {
    private static final String TAG = "AgentCore";

    // Settings.Global.POWER_BUTTON_LONG_PRESS and PhoneWindowManager's
    // LONG_PRESS_POWER_ASSISTANT. The setting overrides config_longPressOnPowerBehavior.
    private static final String POWER_BUTTON_LONG_PRESS = "power_button_long_press";
    private static final int LONG_PRESS_POWER_ASSISTANT = 5;

    private static final String PREFS = "setup";
    private static final String HOME_CLAIMED = "home_claimed";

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

    static void ensure(Context context) {
        // Set only when unset, so a later choice in Settings is respected.
        if (Settings.Global.getString(context.getContentResolver(), POWER_BUTTON_LONG_PRESS) == null) {
            Settings.Global.putInt(context.getContentResolver(), POWER_BUTTON_LONG_PRESS,
                    LONG_PRESS_POWER_ASSISTANT);
            Log.i(TAG, "long-press power set to assistant");
        }

        enableAccessibility(context);

        RoleManager roles = context.getSystemService(RoleManager.class);
        if (roles == null) return;
        if (!roles.isRoleHeld(RoleManager.ROLE_ASSISTANT)) {
            roles.addRoleHolderAsUser(RoleManager.ROLE_ASSISTANT, context.getPackageName(), 0,
                    Process.myUserHandle(), context.getMainExecutor(),
                    ok -> Log.i(TAG, "assistant role " + (ok ? "taken" : "NOT taken")));
        }
        claimHome(context, roles);
    }

    /**
     * Makes HomeActivity the default home, once. On a fresh image the HOME intent
     * filter's priority may already pick it; this also covers devices whose data
     * already has Trebuchet as home. A later choice in Settings is respected.
     * Back to Trebuchet: adb shell cmd role add-role-holder android.app.role.HOME com.android.launcher3
     */
    private static void claimHome(Context context, RoleManager roles) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (prefs.getBoolean(HOME_CLAIMED, false)) return;
        String me = context.getPackageName();
        if (roles.getRoleHolders(RoleManager.ROLE_HOME).contains(me)) {
            prefs.edit().putBoolean(HOME_CLAIMED, true).apply();
            return;
        }
        roles.addRoleHolderAsUser(RoleManager.ROLE_HOME, me, 0, Process.myUserHandle(),
                context.getMainExecutor(), ok -> {
                    Log.i(TAG, "home role " + (ok ? "taken" : "NOT taken"));
                    if (!ok) return;
                    prefs.edit().putBoolean(HOME_CLAIMED, true).apply();
                    // Show the new home now rather than on the next Home press.
                    context.startActivity(new Intent(Intent.ACTION_MAIN)
                            .addCategory(Intent.CATEGORY_HOME)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                });
    }
}
