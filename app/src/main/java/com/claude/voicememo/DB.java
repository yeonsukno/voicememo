package com.claude.voicememo;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

final class DB extends SQLiteOpenHelper {
    static final class Memo {
        long id;
        String title = "";
        String body = "";
        long created, updated;
        int recCount;
    }

    static final class Rec {
        long id, memoId;
        String path;
        long duration, created;
    }

    private static DB inst;

    static synchronized DB get(Context c) {
        if (inst == null) inst = new DB(c.getApplicationContext());
        return inst;
    }

    private DB(Context c) {
        super(c, "memos.db", null, 1);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE memos(_id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL DEFAULT '', body TEXT NOT NULL DEFAULT '', created INTEGER, updated INTEGER)");
        db.execSQL("CREATE TABLE recs(_id INTEGER PRIMARY KEY AUTOINCREMENT, memo_id INTEGER, path TEXT, duration INTEGER, created INTEGER)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldV, int newV) {}

    private static String s(Cursor c, int i) {
        String v = c.getString(i);
        return v == null ? "" : v;
    }

    long createMemo() {
        long now = System.currentTimeMillis();
        ContentValues v = new ContentValues();
        v.put("title", "");
        v.put("body", "");
        v.put("created", now);
        v.put("updated", now);
        return getWritableDatabase().insert("memos", null, v);
    }

    Memo getMemo(long id) {
        Cursor c = getReadableDatabase().rawQuery("SELECT _id,title,body,created,updated FROM memos WHERE _id=?",
                new String[]{String.valueOf(id)});
        try {
            if (!c.moveToFirst()) return null;
            Memo m = new Memo();
            m.id = c.getLong(0);
            m.title = s(c, 1);
            m.body = s(c, 2);
            m.created = c.getLong(3);
            m.updated = c.getLong(4);
            return m;
        } finally {
            c.close();
        }
    }

    void updateMemo(long id, String title, String body) {
        ContentValues v = new ContentValues();
        v.put("title", title);
        v.put("body", body);
        v.put("updated", System.currentTimeMillis());
        getWritableDatabase().update("memos", v, "_id=?", new String[]{String.valueOf(id)});
    }

    private void touch(long id) {
        ContentValues v = new ContentValues();
        v.put("updated", System.currentTimeMillis());
        getWritableDatabase().update("memos", v, "_id=?", new String[]{String.valueOf(id)});
    }

    List<Memo> list(String q) {
        String like = "%" + q + "%";
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT m._id,m.title,m.body,m.created,m.updated,(SELECT COUNT(*) FROM recs r WHERE r.memo_id=m._id) " +
                        "FROM memos m WHERE m.title LIKE ? OR m.body LIKE ? ORDER BY m.updated DESC",
                new String[]{like, like});
        List<Memo> out = new ArrayList<Memo>();
        try {
            while (c.moveToNext()) {
                Memo m = new Memo();
                m.id = c.getLong(0);
                m.title = s(c, 1);
                m.body = s(c, 2);
                m.created = c.getLong(3);
                m.updated = c.getLong(4);
                m.recCount = c.getInt(5);
                out.add(m);
            }
        } finally {
            c.close();
        }
        return out;
    }

    List<Rec> recs(long memoId) {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT _id,memo_id,path,duration,created FROM recs WHERE memo_id=? ORDER BY created ASC",
                new String[]{String.valueOf(memoId)});
        List<Rec> out = new ArrayList<Rec>();
        try {
            while (c.moveToNext()) {
                Rec r = new Rec();
                r.id = c.getLong(0);
                r.memoId = c.getLong(1);
                r.path = s(c, 2);
                r.duration = c.getLong(3);
                r.created = c.getLong(4);
                out.add(r);
            }
        } finally {
            c.close();
        }
        return out;
    }

    long addRec(long memoId, String path, long duration) {
        ContentValues v = new ContentValues();
        v.put("memo_id", memoId);
        v.put("path", path);
        v.put("duration", duration);
        v.put("created", System.currentTimeMillis());
        long id = getWritableDatabase().insert("recs", null, v);
        touch(memoId);
        return id;
    }

    void deleteRec(Rec r) {
        new File(r.path).delete();
        getWritableDatabase().delete("recs", "_id=?", new String[]{String.valueOf(r.id)});
    }

    void deleteMemo(long id) {
        for (Rec r : recs(id)) new File(r.path).delete();
        String[] a = new String[]{String.valueOf(id)};
        getWritableDatabase().delete("recs", "memo_id=?", a);
        getWritableDatabase().delete("memos", "_id=?", a);
    }
}
