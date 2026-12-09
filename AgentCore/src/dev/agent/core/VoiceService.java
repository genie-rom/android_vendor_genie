/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import android.util.Log;

/**
 * Hosts the live voice conversation (RealtimeSession) as a microphone foreground
 * service, so it keeps the mic after the assist panel closes and while the agent
 * operates other apps. Started from AssistActivity while it is on screen, which
 * is what lets a foreground service use the mic.
 *
 * Summoning Genie again while a conversation is live ends it.
 */
public class VoiceService extends Service implements RealtimeSession.Host {
    private static final String TAG = "AgentCore";
    private static final String CHANNEL = "voice";
    private static final int NOTIFICATION_ID = 1;
    private static final String ACTION_STOP = "dev.agent.core.action.STOP_VOICE";
    /** Debug: URL of a 16-bit WAV to use instead of the mic (DebugAsk extra "wav"). */
    static final String EXTRA_WAV_URL = "wav";

    private RealtimeSession session;

    /** Starts a conversation, or ends the one that is live. */
    static void toggle(Context context, String wavUrl) {
        Intent i = new Intent(context, VoiceService.class);
        if (wavUrl != null) i.putExtra(EXTRA_WAV_URL, wavUrl);
        context.startForegroundService(i);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Every startForegroundService() must be answered with startForeground().
        startForeground(NOTIFICATION_ID, notification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        if (intent == null || ACTION_STOP.equals(intent.getAction()) || session != null) {
            if (session != null) session.stop("stopped by the user");
            else stopSelf();
            return START_NOT_STICKY;
        }
        String wav = intent.getStringExtra(EXTRA_WAV_URL);
        AgentConfig config = new AgentConfig(this);
        session = new RealtimeSession(this, config,
                wav != null ? VoiceInput.wav(wav) : VoiceInput.mic(), this);
        session.start();
        Log.i(TAG, "voice session starting (" + config.realtimeModel()
                + (wav != null ? ", wav " + wav : ", mic") + ")");
        return START_NOT_STICKY;
    }

    @Override
    public void onEnded(String why, boolean error) {
        new android.os.Handler(getMainLooper()).post(() -> {
            session = null;
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        });
    }

    @Override
    public void onDestroy() {
        if (session != null) session.stop("service destroyed");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private Notification notification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Talking with Genie",
                NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop = PendingIntent.getService(this, 0,
                new Intent(this, VoiceService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Genie is listening")
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Stop", stop).build())
                .build();
    }
}
