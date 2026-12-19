package com.digitaldropkick.sweep;

import static org.junit.Assert.*;
import org.junit.Test;

public final class SweepLabelTest {
  @Test public void onlyVerifiedUnchangedEquipmentGetsAnUnqualifiedTitle() {
    assertEquals("Bench", SweepActivity.assetLabel(" Bench ", "verified", false));
    for (String rank : new String[] {"probable", "unclassified", null, ""})
      assertEquals("Possible · Bench", SweepActivity.assetLabel("Bench", rank, false));
    assertEquals("", SweepActivity.assetLabel("Bench", "verified", true));
    assertEquals("", SweepActivity.assetLabel("Bench", "disputed", false));
    assertEquals("", SweepActivity.assetLabel(null, "verified", false));
    assertEquals("", SweepActivity.assetLabel("  ", "verified", false));
    assertEquals("Test Radio", SweepActivity.assetLabel("Test\nRadio", "verified", false));
  }
}
