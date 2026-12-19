package com.digitaldropkick.pocket;

final class Coverage {
    static int extension(long end, long now, int seconds) {
        return end > now && seconds > 0 && seconds < 3600 ? Math.min(300, 3600-seconds) : 0;
    }

    static String remaining(long end, long now) {
        if (end <= now) return "TIME UP · checking save";
        long seconds = (end-now+999)/1000;
        return seconds/60+"m "+seconds%60+"s left";
    }
}
