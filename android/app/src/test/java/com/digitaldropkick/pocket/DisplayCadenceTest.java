package com.digitaldropkick.pocket;

import org.junit.Test;
import static org.junit.Assert.*;

public final class DisplayCadenceTest {
    @Test public void onlyServiceOwnedPeriodicFramesCanWait() {
        assertTrue(EnvironmentEngine.displayDue(1200,1000,-1,false));
        assertTrue(EnvironmentEngine.displayDue(100,-1,-1,true));
        assertFalse(EnvironmentEngine.displayDue(1499,1000,1450,true));
        assertTrue(EnvironmentEngine.displayDue(1900,1000,1400,true));
        assertFalse(EnvironmentEngine.displayDue(4500,1000,1400,true));
        assertTrue(EnvironmentEngine.displayDue(5000,1000,1400,true));
    }
}
