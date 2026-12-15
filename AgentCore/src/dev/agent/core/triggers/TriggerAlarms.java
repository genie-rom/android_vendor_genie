/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.triggers;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * One exact AlarmManager alarm per time trigger, delivered to TriggerReceiver.
 * Exact and allowed while idle, so a 4 AM trigger is not pushed back by Doze.
 */
final class TriggerAlarms {
    private static final String TAG = "AgentCore";

    private final Context context;
    private final AlarmManager am;

    TriggerAlarms(Context context) {
        this.context = context;
        am = context.getSystemService(AlarmManager.class);
    }

    void set(long id, long at) {
        PendingIntent pi = intent(id);
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        } catch (SecurityException e) {
            // No exact-alarm permission (a non-system install): a little late beats never.
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        }
        Log.i(TAG, "trigger #" + id + " armed for " + Trigger.format(at));
    }

    void cancel(long id) { am.cancel(intent(id)); }

    private PendingIntent intent(long id) {
        Intent i = new Intent(TriggerReceiver.ACTION_FIRE)
                .setClass(context, TriggerReceiver.class)
                .putExtra(TriggerReceiver.EXTRA_ID, id);
        return PendingIntent.getBroadcast(context, (int) id, i,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }
}
