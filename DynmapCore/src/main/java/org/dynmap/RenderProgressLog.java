package org.dynmap;

import java.util.concurrent.TimeUnit;

/** Time-based limit for unsolicited progress; on-demand status never consumes this budget. */
final class RenderProgressLog {
    static final int DEFAULT_SECONDS = 300;

    static String line(String world, String maps, String phase, long completed, long total, boolean exact) {
        String count = total > 0 ? RenderProgress.percent(completed, total, exact) : completed + " processed";
        return "[MCCMap] " + world + "/" + maps + " — " + phase + " (" + count + ")";
    }

    private long last;
    private boolean sent;
    synchronized boolean due(long now,long intervalNanos) {
        if(intervalNanos<=0)return false;
        if(sent&&now-last<intervalNanos)return false;
        sent=true;last=now;return true;
    }
    static long interval(ConfigurationNode config) {
        int seconds=config.getInteger("render-progress-log-interval-seconds",DEFAULT_SECONDS);
        return seconds<=0?0:TimeUnit.SECONDS.toNanos(Math.max(5,Math.min(3600,seconds)));
    }
}
