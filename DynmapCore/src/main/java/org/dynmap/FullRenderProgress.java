package org.dynmap;

import java.util.Locale;

/** Inventory positions are conservative coverage, not a count of images still to write. */
final class FullRenderProgress {
    record Counts(long checked, long existing, long missingProcessed, long rendered, long empty) {}

    static Counts missing(long total, long remaining, long deferred, long unfinished, long rendered) {
        long checked = Math.max(0, total - remaining);
        long existing = Math.max(0, Math.min(checked, deferred));
        long processed = Math.max(0, checked - existing - Math.max(0, unfinished));
        // In-flight render calls may already have incremented the renderer's counter.
        long completedRenders = Math.max(0, Math.min(processed, rendered));
        return new Counts(checked, existing, processed, completedRenders, processed - completedRenders);
    }

    static long refreshed(long total, long pending, long unfinished) {
        return Math.max(0, total - pending - Math.max(0, unfinished));
    }

    static String describeCounts(Counts counts, long total) {
        String coverage = total > 0
            ? String.format(Locale.ROOT, "%.1f%% coverage checked (%d / %d potential tile positions)",
                Math.min(100.0, 100.0 * counts.checked() / total), counts.checked(), total)
            : "coverage checked: " + counts.checked() + " potential tile positions";
        return coverage + "; existing deferred: " + counts.existing()
            + "; missing candidates processed: " + counts.missingProcessed()
            + " (rendered: " + counts.rendered() + ", empty: " + counts.empty() + ")";
    }

}
