package com.beibei.voice;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/** Lịch nhắc + nhật ký nhắc, lưu local SQLite trên máy. */
public class Db extends SQLiteOpenHelper {
    public static class Reminder {
        public long id;
        public String title;
        public long triggerAt;
        public boolean repeatDaily;
        public boolean enabled;
        /** Khác null khi lịch được đồng bộ từ Vercel. Lịch giọng nói để trống. */
        public String externalId;
    }

    private static Db instance;

    public static synchronized Db get(Context c) {
        if (instance == null) instance = new Db(c.getApplicationContext());
        return instance;
    }

    private Db(Context c) { super(c, "beibei.db", null, 4); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE reminders(id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "title TEXT NOT NULL, trigger_at INTEGER NOT NULL," +
                "repeat_daily INTEGER NOT NULL DEFAULT 0, enabled INTEGER NOT NULL DEFAULT 1," +
                "created_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE reminder_log(id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "reminder_id INTEGER, title TEXT, scheduled_at INTEGER," +
                "spoken_at INTEGER, response TEXT, responded_at INTEGER," +
                "repeat_count INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE chat_log(id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "ts INTEGER NOT NULL, role TEXT NOT NULL, text TEXT NOT NULL)");
        db.execSQL("ALTER TABLE reminders ADD COLUMN external_id TEXT");
        db.execSQL("CREATE TABLE IF NOT EXISTS memories(id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "person TEXT NOT NULL, type TEXT NOT NULL, content TEXT NOT NULL," +
                "embedding TEXT, source TEXT NOT NULL DEFAULT 'voice'," +
                "external_id TEXT UNIQUE, created_at INTEGER NOT NULL)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int o, int n) {
        db.execSQL("CREATE TABLE IF NOT EXISTS chat_log(id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "ts INTEGER NOT NULL, role TEXT NOT NULL, text TEXT NOT NULL)");
        try { db.execSQL("ALTER TABLE reminders ADD COLUMN external_id TEXT"); }
        catch (Exception ignored) { }
        db.execSQL("CREATE TABLE IF NOT EXISTS memories(id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "person TEXT NOT NULL, type TEXT NOT NULL, content TEXT NOT NULL," +
                "embedding TEXT, source TEXT NOT NULL DEFAULT 'voice'," +
                "external_id TEXT UNIQUE, created_at INTEGER NOT NULL)");
    }

    // ---------- Trí nhớ gia đình (lưu tại máy) ----------

    public static class Memory {
        public long id; public String person, type, content, embedding;
    }

    public boolean hasMemoryExternalId(String externalId) {
        if (externalId == null || externalId.isEmpty()) return false;
        Cursor c = getReadableDatabase().query("memories", new String[]{"id"},
                "external_id=?", new String[]{externalId}, null, null, null);
        try {
            return c.moveToFirst();
        } finally {
            c.close();
        }
    }

    public long addMemory(String person, String type, String content,
                          String embedding, String source, String externalId) {
        if (externalId != null && hasMemoryExternalId(externalId)) {
            return -1;
        }
        ContentValues v = new ContentValues();
        v.put("person", person); v.put("type", type); v.put("content", content);
        if (embedding != null) v.put("embedding", embedding);
        v.put("source", source);
        if (externalId != null) v.put("external_id", externalId);
        v.put("created_at", System.currentTimeMillis());
        return getWritableDatabase().insert("memories", null, v);
    }

    public java.util.List<Memory> listMemories(String person) {
        java.util.List<Memory> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("memories", null,
                person == null ? null : "(person=? OR person='gia_dinh')",
                person == null ? null : new String[]{person}, null, null, "id DESC", "500");
        while (c.moveToNext()) {
            Memory m = new Memory();
            m.id = c.getLong(c.getColumnIndexOrThrow("id"));
            m.person = c.getString(c.getColumnIndexOrThrow("person"));
            m.type = c.getString(c.getColumnIndexOrThrow("type"));
            m.content = c.getString(c.getColumnIndexOrThrow("content"));
            m.embedding = c.getString(c.getColumnIndexOrThrow("embedding"));
            out.add(m);
        }
        c.close();
        return out;
    }

    public int forgetMemories(String keyword) {
        return getWritableDatabase().delete("memories", "content LIKE ?",
                new String[]{"%" + keyword + "%"});
    }

    /** Lưu một lượt trò chuyện để Ly Ly nhớ ngữ cảnh dài qua các phiên. */
    public void addChat(String role, String text) {
        if (text == null || text.trim().isEmpty()) return;
        ContentValues v = new ContentValues();
        v.put("ts", System.currentTimeMillis());
        v.put("role", role);
        v.put("text", text.trim());
        getWritableDatabase().insert("chat_log", null, v);
        // Giữ tối đa 400 lượt gần nhất.
        getWritableDatabase().execSQL(
                "DELETE FROM chat_log WHERE id NOT IN (SELECT id FROM chat_log ORDER BY id DESC LIMIT 400)");
    }

    /** Ngữ cảnh các cuộc trò chuyện gần đây (7 ngày, tối đa ~3000 ký tự) để cấp cho phiên mới. */
    public String recentChatContext() {
        long since = System.currentTimeMillis() - 7L * 24 * 3600 * 1000;
        Cursor c = getReadableDatabase().query("chat_log", null, "ts>=?",
                new String[]{String.valueOf(since)}, null, null, "id DESC", "24");
        java.util.ArrayList<String> lines = new java.util.ArrayList<>();
        SimpleDateFormat f = new SimpleDateFormat("dd/MM HH:mm", new Locale("vi", "VN"));
        f.setTimeZone(TimeZone.getTimeZone("Asia/Ho_Chi_Minh"));
        int chars = 0;
        while (c.moveToNext()) {
            String prefix = "[" + f.format(new Date(c.getLong(c.getColumnIndexOrThrow("ts")))) + "] "
                    + c.getString(c.getColumnIndexOrThrow("role")) + ": ";
            // A single long narrated reply must not empty the whole history. Keep the
            // opening and latest details of each long message, and room for prior exchanges.
            int budget = Math.min(900, 3000 - chars - prefix.length() - 1);
            if (budget < 100) break;
            String line = prefix + StoryPlayback.contextExcerpt(
                    c.getString(c.getColumnIndexOrThrow("text")), budget);
            chars += line.length() + 1;
            lines.add(line);
        }
        c.close();
        java.util.Collections.reverse(lines);
        return String.join("\n", lines);
    }

    public long addReminder(String title, long triggerAt, boolean repeatDaily) {
        ContentValues v = new ContentValues();
        v.put("title", title);
        v.put("trigger_at", triggerAt);
        v.put("repeat_daily", repeatDaily ? 1 : 0);
        v.put("enabled", 1);
        v.put("created_at", System.currentTimeMillis());
        return getWritableDatabase().insert("reminders", null, v);
    }

    public List<Reminder> listReminders(boolean onlyEnabled) {
        List<Reminder> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("reminders", null,
                onlyEnabled ? "enabled=1" : null, null, null, null, "trigger_at ASC");
        while (c.moveToNext()) {
            Reminder r = new Reminder();
            r.id = c.getLong(c.getColumnIndexOrThrow("id"));
            r.title = c.getString(c.getColumnIndexOrThrow("title"));
            r.triggerAt = c.getLong(c.getColumnIndexOrThrow("trigger_at"));
            r.repeatDaily = c.getInt(c.getColumnIndexOrThrow("repeat_daily")) == 1;
            r.enabled = c.getInt(c.getColumnIndexOrThrow("enabled")) == 1;
            int extIdx = c.getColumnIndex("external_id");
            if (extIdx >= 0 && !c.isNull(extIdx)) r.externalId = c.getString(extIdx);
            out.add(r);
        }
        c.close();
        return out;
    }

    public Reminder getReminder(long id) {
        for (Reminder r : listReminders(false)) if (r.id == id) return r;
        return null;
    }

    /** Đồng bộ lịch từ Vercel: thêm/sửa theo external_id, xóa lịch Vercel không còn nữa. */
    public java.util.List<Long> syncManagedReminders(java.util.List<Object[]> items) {
        // items: {externalId, title, triggerAt, repeatDaily}
        java.util.List<Long> removedIds = new java.util.ArrayList<>();
        SQLiteDatabase db = getWritableDatabase();
        java.util.Set<String> keep = new java.util.HashSet<>();
        for (Object[] it : items) {
            String ext = (String) it[0];
            keep.add(ext);
            ContentValues v = new ContentValues();
            v.put("title", (String) it[1]);
            v.put("trigger_at", (Long) it[2]);
            v.put("repeat_daily", (Boolean) it[3] ? 1 : 0);
            v.put("enabled", 1);
            v.put("external_id", ext);
            int updated = db.update("reminders", v, "external_id=?", new String[]{ext});
            if (updated == 0) {
                v.put("created_at", System.currentTimeMillis());
                db.insert("reminders", null, v);
            }
        }
        Cursor c = db.query("reminders", new String[]{"id", "external_id"},
                "external_id IS NOT NULL", null, null, null, null);
        while (c.moveToNext()) {
            if (!keep.contains(c.getString(1))) removedIds.add(c.getLong(0));
        }
        c.close();
        for (long id : removedIds) db.delete("reminders", "id=?", new String[]{String.valueOf(id)});
        return removedIds;
    }

    public boolean deleteReminder(long id) {
        return getWritableDatabase().delete("reminders", "id=?",
                new String[]{String.valueOf(id)}) > 0;
    }

    public void updateTrigger(long id, long triggerAt, boolean enabled) {
        ContentValues v = new ContentValues();
        v.put("trigger_at", triggerAt);
        v.put("enabled", enabled ? 1 : 0);
        getWritableDatabase().update("reminders", v, "id=?",
                new String[]{String.valueOf(id)});
    }

    public long addLog(long reminderId, String title, long scheduledAt, long spokenAt) {
        ContentValues v = new ContentValues();
        v.put("reminder_id", reminderId);
        v.put("title", title);
        v.put("scheduled_at", scheduledAt);
        v.put("spoken_at", spokenAt);
        v.put("response", "chưa phản hồi");
        v.put("repeat_count", 0);
        return getWritableDatabase().insert("reminder_log", null, v);
    }

    public void updateLog(long logId, String response, int repeatCount) {
        ContentValues v = new ContentValues();
        v.put("response", response);
        v.put("responded_at", System.currentTimeMillis());
        v.put("repeat_count", repeatCount);
        getWritableDatabase().update("reminder_log", v, "id=?",
                new String[]{String.valueOf(logId)});
    }

    public static String fmtTime(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("HH:mm dd/MM/yyyy", new Locale("vi", "VN"));
        f.setTimeZone(TimeZone.getTimeZone("Asia/Ho_Chi_Minh"));
        return f.format(new Date(ms));
    }

    public JSONArray remindersJson() throws Exception {
        JSONArray arr = new JSONArray();
        for (Reminder r : listReminders(true)) {
            JSONObject o = new JSONObject();
            o.put("id", r.id);
            o.put("title", r.title);
            o.put("time", fmtTime(r.triggerAt));
            o.put("repeat_daily", r.repeatDaily);
            arr.put(o);
        }
        return arr;
    }

    public JSONArray logJson(int limit) throws Exception {
        JSONArray arr = new JSONArray();
        Cursor c = getReadableDatabase().query("reminder_log", null, null, null,
                null, null, "spoken_at DESC", String.valueOf(Math.max(1, Math.min(limit, 50))));
        while (c.moveToNext()) {
            JSONObject o = new JSONObject();
            o.put("title", c.getString(c.getColumnIndexOrThrow("title")));
            o.put("scheduled_at", fmtTime(c.getLong(c.getColumnIndexOrThrow("scheduled_at"))));
            o.put("spoken_at", fmtTime(c.getLong(c.getColumnIndexOrThrow("spoken_at"))));
            o.put("response", c.getString(c.getColumnIndexOrThrow("response")));
            o.put("repeat_count", c.getInt(c.getColumnIndexOrThrow("repeat_count")));
            arr.put(o);
        }
        c.close();
        return arr;
    }

    public String logText(int limit) {
        try {
            JSONArray a = logJson(limit);
            if (a.length() == 0) return "Chưa có lần nhắc nào.";
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                sb.append("• ").append(o.getString("spoken_at")).append(" — ")
                  .append(o.getString("title")).append(" — ")
                  .append(o.getString("response")).append("\n");
            }
            return sb.toString().trim();
        } catch (Exception e) {
            return "Không đọc được nhật ký.";
        }
    }
}
