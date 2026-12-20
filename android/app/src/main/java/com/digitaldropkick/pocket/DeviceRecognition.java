package com.digitaldropkick.pocket;

import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;

/** A read-only identity view of one published environmental generation. */
final class DeviceRecognition {
  enum Group {
    VERIFIED("Verified equipment", "equipment", "✓", 0xff76eba1),
    FAMILIAR("Familiar", "identities", "≈", 0xff80bfff),
    REVIEW("To review", "identities", "?", 0xffffcd75);
    final String title, unit, symbol;
    final int ink;

    Group(String title, String unit, String symbol, int ink) {
      this.title = title;
      this.unit = unit;
      this.symbol = symbol;
      this.ink = ink;
    }
  }

  static final class Card {
    final String key, title;
    final Group group;
    final List<JSONObject> readings = new ArrayList<>();
    final Set<String> interfaces = new HashSet<>();
    final Set<String> sources = new LinkedHashSet<>();
    boolean personal;
    int priority = 4;
    double reviewWeight;

    Card(String key, String title, Group group) {
      this.key = key;
      this.title = title;
      this.group = group;
    }

    String basis() {
      if (group == Group.VERIFIED)
        return (personal ? "My device" : "Verified registry match")
            + " · "
            + interfaces.size()
            + (interfaces.size() == 1 ? " exact identity" : " exact identities");
      JSONObject r = readings.get(0);
      if (readings.stream().anyMatch(e -> e.has("enrollment_change")))
        return "Verified address · advertised details changed";
      if (group == Group.FAMILIAR)
        return "Marked familiar"
            + (text(r, "relationship").isEmpty() ? "" : " · " + text(r, "relationship"));
      return switch (priority) {
        case 0 -> "Registry assignment needs review";
        case 1 -> "Probable registry match";
        case 2 ->
            r.has("host_candidates")
                ? "Exact host record · check equipment and radio role"
                : "Paired with this phone · ownership unconfirmed";
        default ->
            IdentityReview.isNew(r)
                ? "New to saved history"
                : IdentityReview.RETURNING.equals(r.optString("review_status"))
                    ? "Previously observed"
                    : "Unclassified identity";
      };
    }
  }

  final EnumMap<Group, List<Card>> cards = new EnumMap<>(Group.class);
  final Map<String, Integer> publicClues = new TreeMap<>();
  final long at;
  final String site;
  int identities, latestRows, withoutClassification;
  final Set<String> formats = new HashSet<>();
  final Set<String> types = new HashSet<>();
  final Set<String> models = new HashSet<>();

  String broadcastCounts() {
    return latestRows + " latest readings · " + identities + " exact radio identities"
        + "\nDistinct clues · " + formats.size() + " formats or services · " + types.size()
        + " advertised types · " + models.size() + " model candidates"
        + "\n" + cards.get(Group.VERIFIED).size() + " verified equipment records · "
        + withoutClassification + " readings without classification";
  }

  DeviceRecognition(EnvironmentState state, String enabled) {
    at = state.generated;
    site = state.signalSite == null ? "" : state.signalSite.site;
    for (Group g : Group.values()) cards.put(g, new ArrayList<>());
    Map<String, Card> groups = new LinkedHashMap<>();
    Set<String> heard = new HashSet<>(), lanes = new HashSet<>();
    for (JSONObject row : state.measurements) {
      String src = text(row, "src"), addr = text(row, "addr");
      if (addr.isEmpty()
          || AssetRegistry.protocol(src).isEmpty()
          || !RfEvidence.localRf(row)
          || WifiRoles.wifi(row) && !WifiRoles.accessPoint(row)
          || "dwell".equals(row.optString("class"))
          || row.optBoolean("via_mqtt")
          || !RfEvidence.recent(row.optLong("at"), at, RfEvidence.freshFor(src))
          || !("All".equals(enabled) || enabled.equals(src) || enabled.contains("|" + src + "|")))
        continue;
      String identity = ObservationWindow.identity(row);
      // EnvironmentState supplies one latest measurement for each source and exact radio identity.
      if (!lanes.add(src + "\n" + identity)) continue;
      latestRows++;
      com.digitaldropkick.radio.BroadcastFacts facts = RadioLabel.facts(row);
      formats.addAll(facts.labelsAt("format", "protocol", "service"));
      types.addAll(facts.labelsAt("claimed type"));
      models.addAll(facts.labelsAt("model candidate"));
      if ("unknown".equals(facts.level())) withoutClassification++;
      if (heard.add(identity)) {
        String clue = IdentityReconciliation.publicGroup(row);
        if (!clue.isEmpty()) publicClues.merge(clue, 1, Integer::sum);
      }
      String rank = text(row, "registry_confidence"), asset = text(row, "asset_id");
      boolean conflict = RadioLabel.contested(row);
      boolean verified = rank.equals("verified") && !asset.isEmpty() && !conflict;
      boolean tentative = conflict || rank.equals("probable");
      SignalSite reference = state.signalSite;
      boolean marked =
          rank.equals("familiar")
              || !text(row, "relationship").isEmpty()
              || reference != null && reference.familiar.contains(identity);
      Group group =
          verified ? Group.VERIFIED : !tentative && marked ? Group.FAMILIAR : Group.REVIEW;
      String key = verified ? "asset/" + asset : "radio/" + identity;
      Card card = groups.get(key);
      if (card == null) {
        card = new Card(key, title(row, group), group);
        groups.put(key, card);
        cards.get(group).add(card);
      }
      card.interfaces.add(identity);
      card.sources.add(shortSource(src));
      card.readings.add(row);
      card.personal |=
          verified
              && ("My device".equals(text(row, "relationship"))
                  || reference != null && reference.owned.contains(identity));
      card.reviewWeight = Math.max(card.reviewWeight, IdentityReconciliation.priority(row));
      card.priority =
          Math.min(
              card.priority,
              conflict
                  ? 0
                  : rank.equals("probable")
                      ? 1
                      : (row.optBoolean("bonded") || row.has("host_candidates"))
                          ? 2
                          : 3);
    }
    identities = heard.size();
    Comparator<Card> byName =
        Comparator.comparing((Card c) -> c.title, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(c -> c.key);
    for (List<Card> list : cards.values()) {
      list.sort(
          list == cards.get(Group.REVIEW)
              ? Comparator.comparingInt((Card c) -> c.priority)
                  .thenComparing(Comparator.comparingDouble((Card c) -> c.reviewWeight).reversed())
                  .thenComparing(byName)
              : byName);
      for (Card c : list)
        c.readings.sort(
            Comparator.comparingLong((JSONObject r) -> r.optLong("at"))
                .reversed()
                .thenComparing(r -> r.optString("src"))
                .thenComparing(r -> r.optString("addr")));
    }
  }

  static String text(JSONObject o, String key) {
    return o == null || o.isNull(key) ? "" : RfEvidence.bounded(o.optString(key)).trim();
  }

  static String shortSource(String src) {
    if (RfEvidence.BLE.equals(src)) return "BLE";
    if (PhoneBluetooth.CLASSIC.equals(src)) return "BT Classic";
    return src;
  }

  static String assetLabel(JSONObject row) {
    String name = text(row, "asset_name"), rank = text(row, "registry_confidence");
    if (name.isEmpty() || RadioLabel.contested(row)) return "";
    return rank.equals("verified") ? name : "Possible · " + name;
  }

  static String title(JSONObject row, Group group) {
    String name = text(row, "asset_name"), rank = text(row, "registry_confidence");
    if (RadioLabel.contested(row))
      return "Review · " + (RadioLabel.applies(row) ? RadioLabel.title(row) : shortSource(text(row, "src")));
    if ((group == Group.VERIFIED || rank.equals("probable")) && !name.isEmpty())
      return rank.equals("probable") ? "Possible · " + name : name;
    JSONArray matches = row.optJSONArray("host_candidates");
    if (matches != null
        && matches.length() == 1
        && group == Group.REVIEW
        && matches.optJSONObject(0) != null)
      return "Possible · " + text(matches.optJSONObject(0), "name");
    if (group == Group.FAMILIAR && !text(row, "label").isEmpty()) return text(row, "label");
    String src = text(row, "src"), advertised = text(row, "name");
    if ((src.equals(RfEvidence.WIFI) || src.equals(RfEvidence.NATIVE)) && row.has("ssid_state"))
      advertised = WifiFamily.ssid(row);
    if (RadioLabel.applies(row)) return RadioLabel.title(row);
    if (!advertised.isEmpty()
        && !advertised.equals("BLE advertisement")
        && !advertised.equals("Mesh packet")) return advertised;
    return src.equals(RfEvidence.LORA)
        ? "Mesh node " + text(row, "addr")
        : src.equals(RfEvidence.BLE) ? "Unnamed BLE advertiser" : shortSource(src) + " identity";
  }

  static String radioEvidence(JSONObject r) {
    String src = text(r, "src");
    if (RfEvidence.BLE.equals(src)) {
      List<String> clues = new ArrayList<>();
      if (RadioLabel.applies(r)) clues.add(RadioLabel.facts(r).title());
      JSONObject meta = r.optJSONObject("metadata");
      if (meta != null) {
        addAssignment(clues, meta.optJSONArray("companies"), "Company ID", "company", "id");
        addAssignment(clues, meta.optJSONArray("services"), "Service", "signature", "uuid");
      }
      if ("random".equalsIgnoreCase(text(r, "address_type"))) clues.add("Random address");
      if (r.optBoolean("bonded")) clues.add("Local bond");
      return String.join(" · ", clues);
    }
    if (RfEvidence.WIFI.equals(src) || RfEvidence.NATIVE.equals(src)) {
      String network = r.has("ssid_state") ? WifiFamily.ssid(r) : text(r, "name");
      return "AP BSSID"
          + (network.isEmpty() ? "" : " · " + network)
          + (r.optInt("mhz") > 0 ? " · " + r.optInt("mhz") + " MHz" : "");
    }
    if (RfEvidence.LORA.equals(src))
      return "Source node · receiving-link signal · " + r.optString("path", "unknown path");
    return r.optBoolean("bonded") ? "Local bond" : "";
  }

  private static void addAssignment(
      List<String> clues, JSONArray values, String prefix, String name, String key) {
    if (values == null) return;
    for (int i = 0; i < values.length(); i++) {
      JSONObject item = values.optJSONObject(i);
      String code = text(item, key);
      if (code.isEmpty()) continue;
      String label = text(item, name);
      if ("Unknown in local reference".equals(label) || "Unlisted service UUID".equals(label))
        label = "";
      clues.add(prefix + " · " + (label.isEmpty() ? code : label + " (" + code + ")"));
      return;
    }
  }

  static String siteEvidence(JSONObject row, EnvironmentState state) {
    List<String> notes = new ArrayList<>();
    if (row.optBoolean("site_expected")) notes.add("Expected · " + state.site);
    SignalSite s = state.signalSite;
    if (s != null
        && s.note.isEmpty()
        && s.seen
            .getOrDefault(row.optString("src"), Collections.emptySet())
            .contains(ObservationWindow.identity(row))) notes.add("Seen at " + s.site);
    return String.join(" · ", notes);
  }
}
