package com.digitaldropkick.pocket;

import java.util.Arrays;

/** Rotation is opt-in for repeated handset passes. A channel is never subdivided. */
final class Rotation {
    static final int[] GROUPS={0,1,3,6};
    static final int[] CLASSIC={0,1,2,5};
    static final int[] REPEAT_MINUTES={20,40,60};

    static int selected(int requested) {
        return REPEAT_MINUTES[choice(REPEAT_MINUTES, requested)];
    }

    /** The recorder can roll between groups. Never shorten an individual native lease. */
    static int repeatMinutes(boolean root, String profile, int groupSize, int requested) {
        int selected = selected(requested);
        if (!root) return selected;
        int required = cycleMinutes(profile, groupSize);
        for (int minutes : REPEAT_MINUTES)
            if (minutes >= selected && minutes >= required) return minutes;
        // Preserve a longer custom whole-plan lease and disclose it before dispatch.
        return required;
    }

    static int choice(int[] choices,int value){
        for(int i=0;i<choices.length;i++)if(choices[i]==value)return i;
        return 0;
    }

    static String group(String profile,int size,int number){
        if(size==0 || !profile.startsWith("custom-"))return profile;
        if(choice(GROUPS,size)==0 || number<0)throw new IllegalArgumentException();
        CustomBeaconPlan source=CustomBeaconPlan.parse(profile);
        int first=number%((source.count+size-1)/size)*size;
        String[] times=new String[source.seconds.length];
        Arrays.fill(times,"0");
        int position=0;
        for(int i=0;i<times.length;i++){
            if(source.seconds[i]==0)continue;
            if(position>=first && position<first+size)times[i]=Integer.toString(source.seconds[i]);
            position++;
        }
        return new CustomBeaconPlan(times).profile;
    }

    static int cycleMinutes(String profile,int size){
        if(size==0)return RoundNative.cycleMinutes(10,profile);
        CustomBeaconPlan full=CustomBeaconPlan.parse(profile);
        int minutes=15;
        for(int i=0;i<(full.count+size-1)/size;i++)
            minutes=Math.max(minutes,RoundNative.cycleMinutes(15,group(profile,size,i)));
        return minutes;
    }

    static boolean leaseFits(long elapsed, long period, long target, long consumed,
                             long available, long reserve) {
        return elapsed >= 0 && period > reserve && target == elapsed / period
                && target > consumed && elapsed % period >= 10_000 && available >= reserve;
    }

    static boolean fitsNext(long remaining,long reserve) {
        return remaining>=reserve+ManagedWifi.SURVEY_INTERVAL+30_000L;
    }

    static boolean due(long now,long next,long end,boolean busy) {
        return !busy && now>=next && end-now>Rounds.CLASSIC_WINDOW+5000;
    }
}
