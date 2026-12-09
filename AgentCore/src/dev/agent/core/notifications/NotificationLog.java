/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.notifications;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * Every notification the phone showed in the last week, so the agent can answer
 * "what did I miss?" even after a notification was dismissed or cleared by its
 * app. One row per notification key: an update replaces the text and keeps the
 * first time it appeared. Stored in AgentCore's private, credential-encrypted
 * storage; nothing leaves the phone until a tool call reads it for the model.
 */
public final class NotificationLog {
    public static final long KEEP_MS = 7L * 24 * 60 * 60 * 1000;
    private static final long PRUNE_EVERY_MS = 60L * 60 * 1000;

    /** One logged notification. removedReason is a NotificationListenerService REASON_*, 0 if still shown. */
    public static final class Entry {
        public String key, pkg, app, title, text;
        public long postedAt, updatedAt, removedAt;
        public int removedReason;
    }

    private static NotificationLog instance;

    private final Helper db;
    private long lastPrune;

    private NotificationLog(Context context) { db = new Helper(context.getApplicationContext()); }

    public static synchronized NotificationLog get(Context context) {
        if (instance == null) instance = new NotificationLog(context);
        return instance;
    }

    /** Adds a notification, or updates it when its key is already logged. */
    public synchronized void posted(Entry e) {
        SQLiteDatabase w = db.getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("pkg", e.pkg);
        v.put("app", e.app);
        v.put("title", e.title);
        v.put("text", e.text);
        v.put("updated_at", e.updatedAt);
        v.put("removed_at", 0);
        v.put("removed_reason", 0);
        if (w.update("notifications", v, "key = ?", new String[] {e.key}) == 0) {
            v.put("key", e.key);
            v.put("posted_at", e.postedAt);
            w.insert("notifications", null, v);
        }
        pruneSometimes(w, e.updatedAt);
    }

    public synchronized void removed(String key, long at, int reason) {
        ContentValues v = new ContentValues();
        v.put("removed_at", at);
        v.put("removed_reason", reason);
        db.getWritableDatabase().update("notifications", v, "key = ? AND removed_at = 0",
                new String[] {key});
    }

    /**
     * Notifications posted or updated since a time, newest first.
     * app filters by app label or package (substring, case-insensitive); empty means all.
     */
    public synchronized List<Entry> since(long sinceMs, String app, int limit) {
        String where = "updated_at >= ?";
        List<String> args = new ArrayList<>();
        args.add(Long.toString(sinceMs));
        if (app != null && !app.isEmpty()) {
            where += " AND (app LIKE ? OR pkg LIKE ?)";
            args.add("%" + app + "%");
            args.add("%" + app + "%");
        }
        List<Entry> out = new ArrayList<>();
        try (Cursor c = db.getReadableDatabase().query("notifications", null, where,
                args.toArray(new String[0]), null, null, "updated_at DESC", Integer.toString(limit))) {
            while (c.moveToNext()) {
                Entry e = new Entry();
                e.key = c.getString(c.getColumnIndexOrThrow("key"));
                e.pkg = c.getString(c.getColumnIndexOrThrow("pkg"));
                e.app = c.getString(c.getColumnIndexOrThrow("app"));
                e.title = c.getString(c.getColumnIndexOrThrow("title"));
                e.text = c.getString(c.getColumnIndexOrThrow("text"));
                e.postedAt = c.getLong(c.getColumnIndexOrThrow("posted_at"));
                e.updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"));
                e.removedAt = c.getLong(c.getColumnIndexOrThrow("removed_at"));
                e.removedReason = c.getInt(c.getColumnIndexOrThrow("removed_reason"));
                out.add(e);
            }
        }
        return out;
    }

    private void pruneSometimes(SQLiteDatabase w, long now) {
        if (now - lastPrune < PRUNE_EVERY_MS) return;
        lastPrune = now;
        w.delete("notifications", "updated_at < ?", new String[] {Long.toString(now - KEEP_MS)});
    }

    private static final class Helper extends SQLiteOpenHelper {
        Helper(Context context) { super(context, "notifications.db", null, 1); }

        @Override
        public void onCreate(SQLiteDatabase d) {
            d.execSQL("CREATE TABLE notifications ("
                    + "key TEXT PRIMARY KEY, pkg TEXT NOT NULL, app TEXT, title TEXT, text TEXT, "
                    + "posted_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, "
                    + "removed_at INTEGER NOT NULL DEFAULT 0, removed_reason INTEGER NOT NULL DEFAULT 0)");
            d.execSQL("CREATE INDEX notifications_updated ON notifications(updated_at)");
        }

        @Override
        public void onUpgrade(SQLiteDatabase d, int from, int to) {}
    }
}
