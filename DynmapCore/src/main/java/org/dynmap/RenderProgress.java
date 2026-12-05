package org.dynmap;

import java.util.Locale;

/** Progress within one map or render phase. */
final class RenderProgress {
    static String percent(long completed, long total, boolean exact) {
        double value = 100.0 * completed / Math.max(total, completed);
        return String.format(Locale.ROOT, exact ? "%.1f%%" : "~%.1f%%", Math.min(exact ? 100 : 99.9, value));
    }

    static String describe(long completed, long total, boolean exact) {
        if (exact && total == 0) return "0 existing tiles to refresh";
        if (total <= 0) return completed + " base tiles processed";
        String units = exact ? " existing tiles processed)" : " base tiles)";
        return percent(completed, total, exact) + " (" + completed + " / " + (exact ? "" : "~") + total + units;
    }
}
