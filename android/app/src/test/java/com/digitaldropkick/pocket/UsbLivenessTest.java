package com.digitaldropkick.pocket;

import static com.digitaldropkick.pocket.UsbLiveness.Step.*;
import static org.junit.Assert.*;

import java.io.IOException;
import org.junit.Test;

public class UsbLivenessTest {
  @Test
  public void tenQuietMinutesNeedNoRfAndNoReopen() {
    UsbLiveness health = new UsbLiveness();
    health.connected(500);
    assertFalse(health.queueStatus(500));
    int sent = 0;
    for (long t = 500; t < 600500; t += 250) {
      UsbLiveness.Step action = health.poll(t);
      assertNotEquals(REOPEN, action);
      if (action == SEND) {
        sent++;
        assertTrue(health.queueStatus(t + 200));
        assertFalse(health.queueStatus(t + 201));
      }
    }
    assertEquals(14, sent);
  }

  @Test
  public void delayedReplyAndStallHaveDifferentOutcomes() {
    UsbLiveness health = new UsbLiveness();
    health.connected(50);
    assertEquals(SEND, health.poll(50));
    assertEquals(WAIT, health.poll(12049));
    assertEquals(SEND, health.poll(12050));
    assertTrue(health.queueStatus(23050));
    assertEquals(WAIT, health.poll(68049));
    assertEquals(SEND, health.poll(68050));
    assertEquals(SEND, health.poll(80050));
    assertEquals(REOPEN, health.poll(92050));
    health.connected(96000);
    assertFalse(health.queueStatus(96000));
    assertEquals(SEND, health.poll(96000));
  }

  @Test
  public void onlyQueueStatusCanAcknowledgeTheEmptyLocalHeartbeat() throws Exception {
    assertArrayEquals(new byte[] {(byte)0x94, (byte)0xc3, 0, 2, 0x3a, 0}, MeshWire.control(7, 0));
    assertTrue(MeshWire.parse(new byte[] {0x5a, 2, 0x10, 8}).queueStatus);
    assertFalse(MeshWire.parse(new byte[] {0x58, 1}).queueStatus);
    assertFalse(MeshWire.parse(new byte[] {0x38, 1}).queueStatus);
    assertFalse(MeshWire.parse(new byte[] {0x12, 0}).queueStatus);
    assertThrows(IOException.class, () -> MeshWire.parse(new byte[] {0x5a, 1, 0x10}));
    assertThrows(IOException.class, () -> MeshWire.parse(new byte[] {0x5a, 2, 0x10}));
  }

  @Test
  public void enrollmentNeedsAnExactFingerprintAndAValidNode() {
    assertTrue(RememberedRadio.matches("abc", "abc", "!01020304"));
    assertFalse(RememberedRadio.matches("abc", "abd", "!01020304"));
    assertFalse(RememberedRadio.matches("", "", "!01020304"));
    assertFalse(RememberedRadio.matches("abc", "abc", ""));
    assertFalse(RememberedRadio.matches("abc", "abc", "!invalid"));
  }

  @Test
  public void aDifferentNodeFailsEvenWhenTheSerialMatches() {
    assertTrue(RememberedRadio.acceptsNode("", "!01020304"));
    assertTrue(RememberedRadio.acceptsNode("!01020304", "!01020304"));
    assertFalse(RememberedRadio.acceptsNode("!01020304", "!01020305"));
    assertFalse(RememberedRadio.acceptsNode("!01020304", ""));
    assertFalse(RememberedRadio.acceptsNode("", "!000000000"));
  }

  @Test
  public void durationIndicesSurviveUpgrade() {
    assertArrayEquals(new int[] {30,120,300,900,1800,3600,600}, HomeReceiver.SECONDS);
    assertEquals(HomeReceiver.LABELS.length, HomeReceiver.SECONDS.length);
    assertEquals(RememberedRadio.SECONDS, HomeReceiver.SECONDS[6]);
  }

  @Test
  public void sameBusAddressAfterChargingCountsAsANewAttachment() {
    int device = 2002;
    assertTrue(RememberedRadio.consume(device, 20_000));
    assertFalse(RememberedRadio.consume(device, 20_001));
    assertFalse(RememberedRadio.consume(device, 20_999));
    assertTrue(RememberedRadio.consume(device, 21_000));
    assertTrue(RememberedRadio.consume(device, 120_000));
    assertTrue(RememberedRadio.consume(device + 1, 120_001));
    assertTrue(RememberedRadio.consume(device + 1, 25));
  }
}
