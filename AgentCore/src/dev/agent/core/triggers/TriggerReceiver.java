/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.triggers;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Time triggers' alarms go off here (ACTION_FIRE). Boot, an app update and clock
 * or time zone changes re-arm every time trigger, since alarms do not survive
 * the first two and the last two move local times.
 */
public class TriggerReceiver extends BroadcastReceiver {
    static final String ACTION_FIRE = "dev.agent.core.action.TRIGGER_TIME";
    static final String EXTRA_ID = "id";

    @Override
    public void onReceive(Context context, Intent intent) {
        Triggers triggers = Triggers.get(context);
        if (ACTION_FIRE.equals(intent.getAction())) {
            triggers.onTime(intent.getLongExtra(EXTRA_ID, 0));
        } else {
            triggers.armAll();
        }
    }
}
