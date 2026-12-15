/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.triggers;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;
import android.telephony.TelephonyManager;
import android.util.Log;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Turns the phone's call state into call trigger events: "incoming" when a call
 * starts ringing, "missed" when it stops ringing without being answered.
 * Registered by the accessibility service, which lives as long as Genie does.
 *
 * Android sends each state change twice, once with the caller's number (to apps
 * that may read the call log, as the system uid can) and once without; the
 * number is kept from whichever copy has it.
 */
public final class CallWatcher extends BroadcastReceiver {
    private static final String TAG = "AgentCore";
    /** How long to wait for the copy of RINGING that carries the number. */
    private static final long NUMBER_WAIT_MS = 600;

    private final Context context;
    private final ScheduledExecutorService worker =
            Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "calls"));

    // Worker thread only.
    private boolean ringing, answered, incomingSent;
    private String number = "";

    private CallWatcher(Context context) { this.context = context.getApplicationContext(); }

    public static CallWatcher start(Context context) {
        CallWatcher w = new CallWatcher(context);
        context.registerReceiver(w, new IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED),
                Context.RECEIVER_EXPORTED);
        return w;
    }

    public void stop(Context context) {
        context.unregisterReceiver(this);
        worker.shutdown();
    }

    @Override
    @SuppressWarnings("deprecation")  // EXTRA_INCOMING_NUMBER: still sent to holders of READ_CALL_LOG
    public void onReceive(Context c, Intent intent) {
        String state = intent.getStringExtra(TelephonyManager.EXTRA_STATE);
        String num = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER);
        if (state == null || worker.isShutdown()) return;
        worker.execute(() -> onState(state, num == null ? "" : num));
    }

    private void onState(String state, String num) {
        if (!num.isEmpty()) number = num;
        if (TelephonyManager.EXTRA_STATE_RINGING.equals(state)) {
            if (!ringing) {
                ringing = true;
                answered = false;
                incomingSent = false;
                worker.schedule(() -> {
                    if (ringing && !incomingSent) {
                        incomingSent = true;
                        report("incoming");
                    }
                }, NUMBER_WAIT_MS, TimeUnit.MILLISECONDS);
            }
        } else if (TelephonyManager.EXTRA_STATE_OFFHOOK.equals(state)) {
            if (ringing) answered = true;
        } else if (TelephonyManager.EXTRA_STATE_IDLE.equals(state)) {
            if (ringing && !answered) report("missed");
            ringing = false;
            number = "";
        }
    }

    private void report(String event) {
        String name = contactName(number);
        Log.i(TAG, "call " + event + (name.isEmpty() ? "" : " from " + name));
        Triggers.get(context).onCall(number, name, event);
    }

    /** The contact's name for a number, or empty. */
    private String contactName(String num) {
        if (num.isEmpty()) return "";
        Uri uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(num));
        try (Cursor c = context.getContentResolver().query(uri,
                new String[] {ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null)) {
            return c != null && c.moveToFirst() ? c.getString(0) : "";
        } catch (RuntimeException e) {
            Log.w(TAG, "contact lookup failed", e);
            return "";
        }
    }
}
