/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.notifications;

import android.app.Notification;
import android.app.Person;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import dev.agent.core.triggers.Triggers;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sees every notification as it is posted, updated and removed (after
 * NotificationManagerService ranks it, alongside SystemUI) and records it in
 * NotificationLog, then lets Triggers match it against notification triggers.
 * AgentSetup grants this listener its access at boot, no user toggle, as with
 * the accessibility service.
 *
 * Left out: Genie's own notifications, ongoing ones (music, downloads, foreground
 * services) and group summaries, whose children are logged one by one.
 */
public final class NotificationListener extends NotificationListenerService {
    private static final String TAG = "AgentCore";
    private static final int MAX_MESSAGES = 5;  // of a chat notification's message history
    /**
     * Test hook: notifications posted with adb (`cmd notification post`) all come
     * from Shell, so a title "App: rest" from Shell is logged as from App, which
     * lets demos and tests stand in for other apps. Only adb can post as Shell.
     */
    private static final String SHELL = "com.android.shell";
    private static final Pattern ADB_APP = Pattern.compile("([^:]{1,40}): (.+)");

    // Disk writes off the main thread, in order.
    private final ExecutorService writer = Executors.newSingleThreadExecutor();

    @Override
    public void onListenerConnected() {
        Log.i(TAG, "notification listener connected");
        StatusBarNotification[] active;
        try {
            active = getActiveNotifications();
        } catch (SecurityException e) {
            Log.w(TAG, "notification listener: no access yet", e);
            return;
        }
        if (active != null) for (StatusBarNotification sbn : active) onNotificationPosted(sbn);
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        NotificationLog.Entry e = entry(this, sbn);
        if (e == null) return;
        writer.execute(() -> {
            NotificationLog.get(this).posted(e);
            Triggers.get(this).onNotification(e);
        });
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn, RankingMap rankingMap, int reason) {
        String key = sbn.getKey();
        long at = System.currentTimeMillis();
        writer.execute(() -> NotificationLog.get(this).removed(key, at, reason));
    }

    @Override
    public void onDestroy() {
        writer.shutdown();
        super.onDestroy();
    }

    /** What to log for a notification, or null to leave it out. */
    private static NotificationLog.Entry entry(Context context, StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        if (sbn.getPackageName().equals(context.getPackageName())) return null;
        if ((n.flags & (Notification.FLAG_ONGOING_EVENT | Notification.FLAG_FOREGROUND_SERVICE)) != 0) return null;
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return null;

        Bundle x = n.extras;
        String title = str(x.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE));
        if (title.isEmpty()) title = str(x.getCharSequence(Notification.EXTRA_TITLE));
        String text = body(x);
        if (title.isEmpty() && text.isEmpty()) return null;

        NotificationLog.Entry e = new NotificationLog.Entry();
        e.key = sbn.getKey();
        e.pkg = sbn.getPackageName();
        e.app = appLabel(context, e.pkg);
        e.title = title;
        Matcher m = ADB_APP.matcher(title);
        if (SHELL.equals(e.pkg) && m.matches()) {
            e.app = m.group(1);
            e.title = m.group(2);
        }
        e.text = text;
        // Android's post time, renewed on every update. Not "now": re-reading the
        // shade when the listener reconnects must not make old notifications new.
        e.postedAt = sbn.getPostTime();
        e.updatedAt = sbn.getPostTime();
        return e;
    }

    /** The readable text: a chat's last messages, an inbox's lines, or the (big) text. */
    private static String body(Bundle x) {
        Parcelable[] messages = x.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable.class);
        if (messages != null && messages.length > 0) {
            StringBuilder b = new StringBuilder();
            for (int i = Math.max(0, messages.length - MAX_MESSAGES); i < messages.length; i++) {
                if (!(messages[i] instanceof Bundle)) continue;
                Bundle m = (Bundle) messages[i];
                String sender = str(m.getCharSequence("sender"));
                Person p = m.getParcelable("sender_person", Person.class);
                if (sender.isEmpty() && p != null) sender = str(p.getName());
                if (b.length() > 0) b.append('\n');
                if (!sender.isEmpty()) b.append(sender).append(": ");
                b.append(str(m.getCharSequence("text")));
            }
            return b.toString();
        }
        CharSequence[] lines = x.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines != null && lines.length > 0) {
            StringBuilder b = new StringBuilder();
            for (CharSequence l : lines) {
                if (b.length() > 0) b.append('\n');
                b.append(str(l));
            }
            return b.toString();
        }
        String big = str(x.getCharSequence(Notification.EXTRA_BIG_TEXT));
        return big.isEmpty() ? str(x.getCharSequence(Notification.EXTRA_TEXT)) : big;
    }

    private static String appLabel(Context context, String pkg) {
        PackageManager pm = context.getPackageManager();
        try {
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    private static String str(CharSequence s) { return s == null ? "" : s.toString().trim(); }
}
