package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.junit.Test;

public class GpsSurveyLocationTest {
  private static final ReceiverPlace HOME = new ReceiverPlace("Home", 1, 1, 50, 4);
  private static final ReceiverPlace.Match IN = ReceiverPlace.Match.INSIDE;
  private static final ReceiverPlace.Match OUT = ReceiverPlace.Match.OUTSIDE;

  @Test
  public void fullMeasuredWindowFitsInsideOneFootprint() {
    GpsSurveyLocation.Window w = new GpsSurveyLocation.Window(HOME, 100000, 130000);
    w.fix(95000, IN);
    w.fix(110000, IN);
    w.fix(125000, IN);
    assertTrue(w.matches());
    assertEquals(3, w.count);
  }

  @Test
  public void startingAndFinishingAtHomeDoesNotAssignATrip() {
    GpsSurveyLocation.Window w = new GpsSurveyLocation.Window(HOME, 100000, 124000);
    w.fix(100000, IN);
    w.fix(110000, OUT);
    w.fix(122000, IN);
    assertFalse(w.matches());
  }

  @Test
  public void noFutureInferenceOrUnobservedInterval() {
    GpsSurveyLocation.Window w = new GpsSurveyLocation.Window(HOME, 100000, 130000);
    w.fix(100002, IN);
    w.fix(115000, IN);
    w.fix(129000, IN);
    assertFalse(w.matches());
    w = new GpsSurveyLocation.Window(HOME, 100000, 130000);
    w.fix(100000, IN);
    w.fix(115001, IN);
    w.fix(130000, IN);
    assertFalse(w.matches());
    w = new GpsSurveyLocation.Window(HOME, 100000, 130000);
    w.fix(99000, IN);
    w.fix(112000, IN);
    w.fix(131000, IN);
    assertFalse(w.matches());
  }

  @Test
  public void aSecondPlaceThatOnlyTouchesTheAccuracyBoundaryIsAmbiguous() {
    GpsSurveyLocation.Window w = new GpsSurveyLocation.Window(HOME, 100000, 105000);
    w.fix(99000, ReceiverPlace.Match.EDGE);
    assertTrue(w.validCoverage());
    assertFalse(w.matches());
    assertFalse(w.outside);
    w.fix(102000, OUT);
    assertTrue(w.outside);
  }

  @Test
  public void boundaryMockAndConflictingFixesBlockAssignment() {
    for (ReceiverPlace.Match other :
        new ReceiverPlace.Match[] {OUT, ReceiverPlace.Match.EDGE, ReceiverPlace.Match.NO_FIX}) {
      GpsSurveyLocation.Window w = new GpsSurveyLocation.Window(HOME, 100000, 110000);
      w.fix(99000, IN);
      w.fix(99000, other);
      w.fix(105000, IN);
      assertFalse(w.matches());
    }
    GpsSurveyLocation.Window w = new GpsSurveyLocation.Window(HOME, 100000, 110000);
    w.fix(92000, OUT);
    w.fix(99000, IN);
    w.fix(105000, IN);
    assertTrue(w.matches());
  }
}
