package io.serenegrace.cylibrarian;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

final class PhotoDatabase extends SQLiteOpenHelper {
  PhotoDatabase(Context context) {
    super(context, "photos.db", null, 1);
  }

  @Override
  public void onCreate(SQLiteDatabase db) {
    db.execSQL(
        "CREATE TABLE photos (id TEXT PRIMARY KEY, size INTEGER NOT NULL, modified INTEGER NOT"
            + " NULL, added INTEGER NOT NULL, generation INTEGER NOT NULL, first_seen INTEGER NOT"
            + " NULL, digest TEXT, checked_origin TEXT, checked INTEGER NOT NULL DEFAULT 0)");
  }

  @Override
  public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
    throw new IllegalStateException("Unsupported database upgrade");
  }

  static final class State {
    final long firstSeen;
    final String digest;
    final String checkedOrigin;
    final long checked;

    State(long firstSeen, String digest, long checked, String checkedOrigin) {
      this.firstSeen = firstSeen;
      this.digest = digest;
      this.checked = checked;
      this.checkedOrigin = checkedOrigin;
    }
  }

  State observe(String id, long size, long modified, long added, long generation, long now) {
    SQLiteDatabase db = getWritableDatabase();
    try (Cursor cursor =
        db.rawQuery(
            "SELECT size,modified,added,generation,first_seen,digest,checked,checked_origin FROM"
                + " photos WHERE id=?",
            new String[] {id})) {
      if (cursor.moveToFirst()
          && cursor.getLong(0) == size
          && cursor.getLong(1) == modified
          && cursor.getLong(2) == added
          && cursor.getLong(3) == generation) {
        return new State(
            cursor.getLong(4), cursor.getString(5), cursor.getLong(6), cursor.getString(7));
      }
    }
    ContentValues values = new ContentValues();
    values.put("id", id);
    values.put("size", size);
    values.put("modified", modified);
    values.put("added", added);
    values.put("generation", generation);
    values.put("first_seen", now);
    db.insertWithOnConflict("photos", null, values, SQLiteDatabase.CONFLICT_REPLACE);
    return new State(now, null, 0, null);
  }

  void update(String id, String digest, long checked, String origin) {
    ContentValues values = new ContentValues();
    values.put("digest", digest);
    values.put("checked", checked);
    values.put("checked_origin", origin);
    getWritableDatabase().update("photos", values, "id=?", new String[] {id});
  }

  void changedContent(String id, String digest, long now) {
    ContentValues values = new ContentValues();
    values.put("digest", digest);
    values.put("first_seen", now);
    values.put("checked", 0);
    values.putNull("checked_origin");
    getWritableDatabase().update("photos", values, "id=?", new String[] {id});
  }

  void clearChecks() {
    getWritableDatabase().execSQL("UPDATE photos SET checked=0");
  }
}
