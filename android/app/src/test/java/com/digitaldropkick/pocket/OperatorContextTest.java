package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import java.time.*;
import java.util.*;
import org.json.*;
import org.junit.Test;

public class OperatorContextTest {
  private static final ZoneId ZONE = ZoneId.of("America/New_York");

  private JSONObject event(String state) throws Exception {
    return OperatorContext.entry(
        state,
        "Test asset",
        "synthetic-asset",
        "Test site",
        "session-a",
        "event",
        ZONE,
        1762000000000L,
        1762000000001L,
        "operator observed");
  }

  @Test
  public void typedTestimonyAndCandidatesStayDistinct() throws Exception {
    for (String state : OperatorContext.STATES)
      assertEquals("context", OperatorContext.checked(event(state)).getString("kind"));
    JSONObject n = event("present").put("address", "02:00:5E:00:53:01");
    assertThrows(JSONException.class, () -> OperatorContext.checked(n));
    n.put("kind", "candidate")
        .put("state", "candidate")
        .put("provenance", "owner-nominated")
        .put("role", "wifi_bssid")
        .put("confidence", "high");
    assertEquals("high", OperatorContext.checked(n).getString("confidence"));
    n.put("confidence", "verified");
    assertThrows(JSONException.class, () -> OperatorContext.checked(n));
  }

  @Test
  public void datePrecisionAndHalfOpenScope() throws Exception {
    LocalDate dst = LocalDate.of(2026, 11, 1);
    long a = dst.atStartOfDay(ZONE).toInstant().toEpochMilli(),
        b = dst.plusDays(1).atStartOfDay(ZONE).toInstant().toEpochMilli();
    JSONObject n = event("present").put("precision", "date").put("from_ms", a).put("to_ms", b);
    assertEquals(25 * 3600000L, b - a);
    OperatorContext.checked(n);
    assertFalse(OperatorContext.overlaps(n, b, b + 1, "session-a"));
    assertFalse(OperatorContext.overlaps(n, a, b, "other-session"));
    assertTrue(OperatorContext.overlaps(n, b - 1, b, "session-a"));
    n.put("session", "");
    assertTrue(OperatorContext.overlaps(n, a, a + 1, "other-session"));
    n.put("to_ms", b - 3600000);
    assertThrows(JSONException.class, () -> OperatorContext.checked(n));
  }

  @Test
  public void duplicateIdsAreIdempotentAndContradictionsAbort() throws Exception {
    JSONObject a = event("moved");
    JSONObject b = new JSONObject(a.toString());
    assertEquals(
        1, OperatorContext.decode(OperatorContext.packet(Arrays.asList(a, b)).toString()).size());
    assertThrows(
        JSONException.class,
        () -> OperatorContext.decode(OperatorContext.packet(Arrays.asList(a, b)) + " unexpected"));
    b.put("state", "powered_off");
    assertThrows(
        JSONException.class,
        () -> OperatorContext.decode(OperatorContext.packet(Arrays.asList(a, b)).toString()));
    a.put("from_ms", "123");
    assertThrows(JSONException.class, () -> OperatorContext.checked(a));
  }

  @Test
  public void rejectUnrecognizedAndOutOfOrderInputs() throws Exception {
    JSONObject n = event("transmitting").put("extra_original", "unexpected");
    assertThrows(JSONException.class, () -> OperatorContext.checked(n));
    n.remove("extra_original");
    n.put("to_ms", n.getLong("from_ms"));
    assertThrows(JSONException.class, () -> OperatorContext.checked(n));
    n.put("to_ms", n.getLong("from_ms") + 1).put("state", "threat");
    assertThrows(JSONException.class, () -> OperatorContext.checked(n));
  }
}
