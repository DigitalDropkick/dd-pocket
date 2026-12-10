package com.digitaldropkick.pocket;

import android.content.ContentValues;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** Restores an extension of this installation's history after comparing its shared prefix. */
final class LocationArchive {
  private static final int LIMIT = 16 * 1024 * 1024;
  private static final String FORMAT = "dd-pocket-location-history-v1";

  static boolean local(Uri uri) {
    String a = uri == null ? null : uri.getAuthority();
    return "com.android.externalstorage.documents".equals(a)
        || "com.android.providers.downloads.documents".equals(a);
  }

  static byte[] read(InputStream stream) throws IOException {
    if (stream == null) throw new IOException("Could not open the selected file");
    try (InputStream in = stream;
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      byte[] buf = new byte[32768];
      int n;
      while ((n = in.read(buf)) != -1) {
        if (out.size() + n > LIMIT) throw new IOException("Location history exceeds 16 MiB");
        out.write(buf, 0, n);
      }
      return out.toByteArray();
    }
  }

  private static String installation(SQLiteDatabase db) {
    return DatabaseUtils.stringForQuery(db, "SELECT id FROM analysis_instance", null);
  }

  static byte[] export(SQLiteDatabase db) throws JSONException {
    JSONArray history = new JSONArray();
    for (JSONObject row : LocationBook.read(db, Long.MAX_VALUE).revisions) history.put(row);
    byte[] bytes =
        new JSONObject()
            .put("schema", FORMAT)
            .put("installation", installation(db))
            .put("revisions", history)
            .toString()
            .getBytes(StandardCharsets.UTF_8);
    if (bytes.length > LIMIT)
      throw new JSONException("This history exceeds the supported restore size");
    return bytes;
  }

  static int restore(SQLiteDatabase db, byte[] bytes, boolean write) throws JSONException {
    JSONObject pack = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
    if (!FORMAT.equals(pack.getString("schema"))
        || !installation(db).equals(pack.getString("installation")))
      throw new JSONException(
          "Choose a location history from this original Pocket database or its verified backup");
    JSONArray revisions = pack.getJSONArray("revisions");
    int inserted = 0;
    db.beginTransactionNonExclusive();
    try {
      LocationBook.State s = LocationBook.read(db, Long.MAX_VALUE);
      for (int i = 0; i < revisions.length(); i++) {
        JSONObject r = revisions.getJSONObject(i);
        if (!"dd-pocket-location-revision-v1".equals(r.getString("schema"))
            || r.getLong("revision") != i + 1
            || r.getLong("at") <= 0) throw new JSONException("Invalid revision sequence");
        if (i < s.revisions.size()) {
          if (!AssetRegistry.canonical(r).equals(AssetRegistry.canonical(s.revisions.get(i))))
            throw new JSONException("Histories disagree at revision " + (i + 1));
          continue;
        }
        JSONArray changes = r.getJSONArray("changes");
        Set<String> seen = new HashSet<>();
        if (changes.length() == 0) throw new JSONException("Empty location revision");
        for (int j = 0; j < changes.length(); j++) {
          JSONObject e = changes.getJSONObject(j);
          LocationBook.checkGroup(s, e);
          String kind = e.getString("kind"), k = e.getString("key"), v = e.getString("after");
          if (k.isEmpty() || k.length() > 2048 || !seen.add(kind + "\u0000" + k))
            throw new JSONException("Invalid or duplicate change");
          if (kind.equals("assignment")
              && !(k.startsWith("survey/")
                  || k.startsWith("snapshot/")
                  || k.startsWith("capture/") || k.matches("segment/[^/]+/[0-9]{1,13}/[0-9]{1,13}"))) throw new JSONException("Unknown survey reference");
          if ((kind.equals("classification") || kind.equals("stationary")) && k.indexOf('\n') <= 0)
            throw new JSONException("Invalid site identity");
          if (kind.equals("location") && !v.isEmpty()) LocationBook.key(v);
          if (!LocationBook.before(s, kind, k).equals(e.getString("before")))
            throw new JSONException("Original site context differs at revision " + (i + 1));
        }
        LocationBook.apply(s, r);
        if (write) {
          ContentValues entry = new ContentValues();
          entry.put("name", String.format(Locale.ROOT, LocationBook.PREFIX + "%016d", i + 1));
          entry.put("row", r.toString());
          db.insertOrThrow("receipt", null, entry);
        }
        inserted++;
      }
      db.setTransactionSuccessful();
      return inserted;
    } finally {
      db.endTransaction();
    }
  }
}
