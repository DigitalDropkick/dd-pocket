package com.digitaldropkick.pocket;

import static com.digitaldropkick.pocket.ReceiverUsb.Step.*;
import static org.junit.Assert.*;

import org.junit.Test;

public class ReceiverUsbTest {
  @Test
  public void onlyValidatedUsbProductIsEligible() {
    assertTrue(ReceiverUsb.supported(0x239a, 0x8029));
    assertFalse(ReceiverUsb.supported(0x1d6b, 0x0002));
    assertFalse(ReceiverUsb.supported(0x239a, 0x0029));
    assertFalse(ReceiverUsb.supported(0x1234, 0x8029));
  }

  @Test
  public void attachmentConsentAndGpsAreIndependent() {
    assertEquals(WAIT, ReceiverUsb.next(0, false, false, false, true));
    assertEquals(ASK_USB, ReceiverUsb.next(1, true, false, false, true));
    assertEquals(WAIT_FOR_GRANT, ReceiverUsb.next(1, true, false, true, true));
    assertEquals(ASK_GPS, ReceiverUsb.next(1, true, true, true, true));
    assertEquals(READY, ReceiverUsb.next(1, true, true, true, false));
    assertEquals(READY, ReceiverUsb.next(1, true, true, false, false));
    assertEquals(CHOOSE, ReceiverUsb.next(2, false, false, false, false));
    assertEquals(ASK_USB, ReceiverUsb.next(2, true, false, false, false));
    assertEquals(WAIT, ReceiverUsb.next(0, false, false, true, false));
  }

  @Test
  public void aPendingRequestCannotOutliveItsBoundOrClockReset() {
    assertTrue(HomeReceiver.inWindow(0, 0));
    assertTrue(HomeReceiver.inWindow(119999, 119999));
    assertFalse(HomeReceiver.inWindow(120000, 2000));
    assertFalse(HomeReceiver.inWindow(2000, 120000));
    assertFalse(HomeReceiver.inWindow(-1, 1000));
    assertFalse(HomeReceiver.inWindow(1000, -1));
  }
}
