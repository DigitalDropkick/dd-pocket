package com.digitaldropkick.pocket;

import org.junit.Test;
import static org.junit.Assert.*;

public class RotationTest {
    @Test public void deferNewDispatchEvenOnCharge() {
        assertFalse(FieldPower.nativeHold(0, 0).isEmpty());
        assertFalse(FieldPower.nativeHold(5, -1).isEmpty());
        assertTrue(FieldPower.nativeHold(6, 2).isEmpty());
        assertFalse(FieldPower.nativeHold(99, 3).isEmpty());
        assertFalse(FieldPower.nativeHold(-1, 5).isEmpty());
    }

    @Test public void minutePerChannelWithRecovery(){
        String profile="custom"+"-60".repeat(12);
        for(int size:new int[]{1,3,6}){
            int[] seen=new int[12];
            for(int g=0;g<12/size;g++){
                String part=Rotation.group(profile,size,g);
                CustomBeaconPlan p=CustomBeaconPlan.parse(part);
                assertEquals(60*size,p.total);
                assertEquals(size,p.count);
                for(int i=0;i<12;i++)seen[i]+=p.seconds[i];
                long reserve=RoundNative.reserve(part);
                assertTrue(reserve>=p.total*1000L+120000L);
                assertFalse(Rotation.fitsNext(reserve+89999,reserve));
                assertTrue(Rotation.fitsNext(reserve+90000,reserve));
            }
            for(int seconds:seen)assertEquals(60,seconds);
            assertEquals(Rotation.group(profile,size,0),Rotation.group(profile,size,12/size));
        }
        assertEquals(profile,Rotation.group(profile,0,1));
        assertEquals(15,Rotation.cycleMinutes(profile,3));
        assertEquals(19,Rotation.cycleMinutes(profile,0));
    }

    @Test public void evenlySpacedRecordingChoicesNeverOverrideSafety(){
        String minute = "custom"+"-60".repeat(12);
        assertArrayEquals(new int[]{20,40,60},Rotation.REPEAT_MINUTES);
        for (int choice : Rotation.REPEAT_MINUTES) {
            assertEquals(choice,Rotation.repeatMinutes(false,null,0,choice));
            assertEquals(choice,Rotation.repeatMinutes(true,minute,3,choice));
            assertEquals(choice,Rotation.repeatMinutes(true,minute,0,choice));
        }
        assertEquals(20,Rotation.selected(-1));
        assertEquals(60,Rotation.repeatMinutes(true,CustomBeaconPlan.DEFAULT,0,20));
        assertEquals(20,Rotation.repeatMinutes(true,CustomBeaconPlan.DEFAULT,3,20));
        String longest = "custom"+"-600".repeat(12);
        assertTrue(Rotation.repeatMinutes(true,longest,0,60)*60000L >=
                RoundNative.reserve(longest)+60000L);
        assertEquals(43,Rotation.cycleMinutes(CustomBeaconPlan.DEFAULT,0));
    }

    @Test public void skipsDisabledChannelsAndWraps(){
        String profile="custom-0-7-0-8-9-0-0-0-10-0-0-0";
        assertEquals("custom-0-7-0-8-9-0-0-0-0-0-0-0",Rotation.group(profile,3,0));
        assertEquals("custom-0-0-0-0-0-0-0-0-10-0-0-0",Rotation.group(profile,3,1));
        assertEquals(Rotation.group(profile,3,0),Rotation.group(profile,3,2));
    }

    @Test public void rollingLeaseKeepsFullReserveAcrossRecordingBoundary(){
        long period=900000L, reserve=375000L;
        assertTrue(Rotation.leaseFits(850000,period,0,-1,950000,reserve));
        assertFalse(Rotation.leaseFits(850000,period,0,-1,50000,reserve));
        assertFalse(Rotation.leaseFits(910000,period,0,-1,1790000,reserve));
        assertFalse(Rotation.leaseFits(910000,period,1,1,1790000,reserve));
        assertTrue(Rotation.leaseFits(910000,period,1,0,1790000,reserve));
        assertFalse(RoundNative.fits(850000,period,0,-1,950000,10000,reserve));
    }

    @Test public void noCatchupBurstOrLateClassic(){
        assertFalse(Rotation.due(59999,60000,100000,false));
        assertFalse(Rotation.due(60000,60000,100000,true));
        assertTrue(Rotation.due(60000,60000,100000,false));
        assertFalse(Rotation.due(60000,60000,91000,false));
    }
}
