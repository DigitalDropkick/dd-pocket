package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

public class SignalChangesTest {
    private JSONObject event(String addr, int power, long at) throws Exception {
        return new JSONObject()
                .put("src", RfEvidence.BLE)
                .put("addr", addr)
                .put("class", "advertisement")
                .put("at", at)
                .put("rssi", power);
    }

    @Test
    public void showsOnlyFreshMeasuredChangesOfTheSameIdentity() throws Exception {
        SignalChanges changes = new SignalChanges();
        JSONObject first = event("bench-a", -73, 100000);
        JSONObject same = event("bench-a", -72, 100001);
        JSONObject moved = event("bench-a", -56, 100002);
        JSONObject other = event("bench-b", -56, 100002);
        changes.update(Collections.singletonList(first), 100000);
        changes.update(Collections.singletonList(same), 100001);
        assertNull(changes.previous(same, 100001));
        changes.update(Arrays.asList(moved, other), 100002);
        assertEquals(-72, changes.previous(moved, 100002).getInt("rssi"));
        assertNull(changes.previous(other, 100002));
        changes.update(Collections.singletonList(moved), 100500);
        assertEquals(-72, changes.previous(moved, 100500).getInt("rssi"));
        assertNull(changes.previous(moved, 110003));
        changes.update(Collections.emptyList(), 100600);
        assertNull(changes.previous(moved, 100600));
        changes.update(Collections.singletonList(first), 200000);
        assertNull(changes.previous(first, 200000));
    }
}
