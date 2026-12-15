/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.triggers;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Triggers and their firings, in SQLite in AgentCore's credential-encrypted
 * storage. Firings are kept a week: they cap how often triggers may run and
 * show what they did.
 */
final class TriggerStore {
    private static final long KEEP_FIRINGS_MS = 7L * 24 * 60 * 60 * 1000;

    private final Helper db;

    TriggerStore(Context context) { db = new Helper(context.getApplicationContext()); }

    /** Saves a new trigger and sets its id. */
    synchronized void insert(Trigger t) {
        ContentValues v = new ContentValues();
        v.put("kind", t.kind.id());
        v.put("spec", t.when.toString());
        v.put("task", t.task);
        v.put("tools", new JSONArray(t.tools).toString());
        v.put("once", t.once ? 1 : 0);
        v.put("created_at", t.createdAt);
        v.put("until_at", t.until);
        v.put("last_event_at", t.lastEventAt);
        t.id = db.getWritableDatabase().insertOrThrow("triggers", null, v);
    }

    synchronized boolean delete(long id) {
        return db.getWritableDatabase().delete("triggers", "id = ?", new String[] {Long.toString(id)}) > 0;
    }

    synchronized void setLastEventAt(long id, long at) {
        ContentValues v = new ContentValues();
        v.put("last_event_at", at);
        db.getWritableDatabase().update("triggers", v, "id = ?", new String[] {Long.toString(id)});
    }

    /** Every trigger, oldest first; kind null means all kinds. */
    synchronized List<Trigger> list(Trigger.Kind kind) {
        String where = kind == null ? null : "kind = ?";
        String[] args = kind == null ? null : new String[] {kind.id()};
        List<Trigger> out = new ArrayList<>();
        try (Cursor c = db.getReadableDatabase().query("triggers", null, where, args, null, null, "id")) {
            while (c.moveToNext()) {
                try {
                    out.add(read(c));
                } catch (JSONException | IllegalArgumentException e) {
                    // A row this version cannot read: leave it out rather than fail every list.
                }
            }
        }
        return out;
    }

    synchronized Trigger get(long id) {
        try (Cursor c = db.getReadableDatabase().query("triggers", null, "id = ?",
                new String[] {Long.toString(id)}, null, null, null)) {
            return c.moveToNext() ? read(c) : null;
        } catch (JSONException | IllegalArgumentException e) {
            return null;
        }
    }

    synchronized void recordFiring(long triggerId, long at, String outcome) {
        SQLiteDatabase w = db.getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("trigger_id", triggerId);
        v.put("at", at);
        v.put("outcome", outcome);
        w.insert("firings", null, v);
        w.delete("firings", "at < ?", new String[] {Long.toString(at - KEEP_FIRINGS_MS)});
    }

    /** Firings since a time, of one trigger, or of all when triggerId is 0. */
    synchronized int firingsSince(long triggerId, long since) {
        String where = triggerId == 0 ? "at >= ?" : "at >= ? AND trigger_id = ?";
        String[] args = triggerId == 0 ? new String[] {Long.toString(since)}
                : new String[] {Long.toString(since), Long.toString(triggerId)};
        try (Cursor c = db.getReadableDatabase().rawQuery("SELECT COUNT(*) FROM firings WHERE " + where, args)) {
            return c.moveToNext() ? c.getInt(0) : 0;
        }
    }

    private static Trigger read(Cursor c) throws JSONException {
        JSONArray toolsJson = new JSONArray(c.getString(c.getColumnIndexOrThrow("tools")));
        List<String> tools = new ArrayList<>();
        for (int i = 0; i < toolsJson.length(); i++) tools.add(toolsJson.getString(i));
        return new Trigger(
                c.getLong(c.getColumnIndexOrThrow("id")),
                Trigger.Kind.of(c.getString(c.getColumnIndexOrThrow("kind"))),
                new JSONObject(c.getString(c.getColumnIndexOrThrow("spec"))),
                c.getString(c.getColumnIndexOrThrow("task")),
                tools,
                c.getInt(c.getColumnIndexOrThrow("once")) != 0,
                c.getLong(c.getColumnIndexOrThrow("created_at")),
                c.getLong(c.getColumnIndexOrThrow("until_at")),
                c.getLong(c.getColumnIndexOrThrow("last_event_at")));
    }

    private static final class Helper extends SQLiteOpenHelper {
        Helper(Context context) { super(context, "triggers.db", null, 1); }

        @Override
        public void onCreate(SQLiteDatabase d) {
            d.execSQL("CREATE TABLE triggers ("
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT NOT NULL, spec TEXT NOT NULL, "
                    + "task TEXT NOT NULL, tools TEXT NOT NULL, once INTEGER NOT NULL, "
                    + "created_at INTEGER NOT NULL, until_at INTEGER NOT NULL DEFAULT 0, "
                    + "last_event_at INTEGER NOT NULL DEFAULT 0)");
            d.execSQL("CREATE TABLE firings (trigger_id INTEGER NOT NULL, at INTEGER NOT NULL, outcome TEXT)");
            d.execSQL("CREATE INDEX firings_at ON firings(at)");
        }

        @Override
        public void onUpgrade(SQLiteDatabase d, int from, int to) {}
    }
}
