package com.digitaldropkick.pocket;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.*;
import org.json.*;

/**
 * Read-only comparison against the existing reviewed survey memberships and per-source coverage.
 */
final class SignalSite {
  final String site, note;
  final Map<String, Set<String>> seen = new HashMap<>();
  final Set<String> owned = new HashSet<>(), familiar = new HashSet<>(), methods = new HashSet<>();
  final Set<Integer> channels = new HashSet<>();

  SignalSite(String site, String note) {
    this.site = site;
    this.note = note;
  }

  boolean comparable(SignalHistory.Lane l) {
    return methods.contains(l.src)
        && (!RfEvidence.NATIVE.equals(l.src) || channels.contains(l.row.optInt("mhz")));
  }

  boolean prior(SignalHistory.Lane l) {
    return seen.getOrDefault(l.src, Collections.emptySet()).contains(l.id);
  }

  interface Loader {
    void run(Runnable task);
  }

  static final class Cache {
    private volatile SignalSite result = new SignalSite("", "Choose a comparison location");
    private volatile String requested = "";
    private String signature = "", lastSelection = "";
    private long checked, retryAfter;
    private boolean loading;

    synchronized SignalSite read(Context ctx, SQLiteDatabase db, long now, Loader background)
        throws JSONException {
      String workspace =
          ctx.getSharedPreferences("location-default", 0).getString("lastWorkspace", "");
      long reference = ctx.getSharedPreferences("live-awareness", 0).getLong("reference", 0);
      String selection = workspace + "/" + reference;
      if (!selection.equals(lastSelection) || now - checked >= 5000) {
        String place = workspace.trim().toLowerCase(Locale.ROOT);
        if (place.isEmpty() && reference > 0) {
          try (Cursor c =
              db.rawQuery(
                  "SELECT site FROM site_reference WHERE id=?",
                  new String[] {Long.toString(reference)})) {
            if (c.moveToFirst()) place = c.getString(0).trim().toLowerCase(Locale.ROOT);
          }
        }
        if (place.isEmpty()) place = "home";
        String token = place;
        try (Cursor c =
            db.rawQuery(
                "SELECT max(name) FROM receipt WHERE name>=? AND name<?",
                new String[] {LocationBook.PREFIX, LocationBook.PREFIX + "~"})) {
          if (c.moveToFirst()) token += "/" + c.getString(0);
        }
        lastSelection = selection;
        if (!token.equals(signature)
            || (result.note.startsWith("History unavailable") && now >= retryAfter)) {
          requested = place;
          signature = token;
          result = new SignalSite(place, "Reading assigned surveys");
        }
        checked = now;
      }
      if (!loading && "Reading assigned surveys".equals(result.note)) {
        loading = true;
        final String token = signature, target = requested;
        background.run(
            () -> {
              SignalSite read;
              try {
                LocationBook.State state = LocationBook.read(db, Long.MAX_VALUE);
                HistoricalSurveys catalog = new HistoricalSurveys();
                catalog.load(db, Collections.emptyList());
                read = derive(catalog, state, target);
              } catch (Exception ex) {
                read =
                    new SignalSite(
                        target, "History unavailable · " + ex.getClass().getSimpleName());
              }
              synchronized (this) {
                if (token.equals(signature)) {
                  result = read;
                  retryAfter = System.currentTimeMillis() + 60000L;
                }
                loading = false;
              }
            });
      }
      return result;
    }
  }

  static SignalSite derive(HistoricalSurveys catalog, LocationBook.State state, String target) {
    String site = state.groups.getOrDefault(target, target);
    List<HistoricalSurveys.Survey> contributions = CumulativeSite.members(catalog, state, site);
    SignalSite s = new SignalSite(site, "");
    for (HistoricalSurveys.Survey v : contributions) {
      if (v.snapshot || v.rows == 0) continue;
      for (Map.Entry<String, Set<String>> entry : v.idsBySource.entrySet()) {
        String src = entry.getKey();
        Set<String> ids = s.seen.computeIfAbsent(src, k -> new HashSet<>());
        for (String id : entry.getValue()) {
          if ("Excluded".equals(state.classify(site, id))) continue;
          ids.add(id);
          if ("Verified owned".equals(state.classify(site, id)) && catalog.asset.containsKey(id))
            s.owned.add(id);
          if ("Familiar environmental".equals(state.classify(site, id))) s.familiar.add(id);
        }
        if (v.eligible(src, v.coverage)) {
          s.methods.add(src);
          if (RfEvidence.NATIVE.equals(src)) s.channels.addAll(v.coverage);
        }
      }
    }
    return s;
  }
}
