package org.dynmap;

import static org.junit.jupiter.api.Assertions.*;
import org.dynmap.utils.TileFlags;
import org.junit.jupiter.api.Test;

class FullRenderProgressTest {
    @Test void existingCoverageIsNotReportedAsNewlyRenderedAndEmptyCandidatesStillCount() {
        var counts = FullRenderProgress.missing(1000, 700, 250, 5, 30);
        assertEquals(300, counts.checked());
        assertEquals(250, counts.existing());
        assertEquals(45, counts.missingProcessed());
        assertEquals(30, counts.rendered());
        assertEquals(15, counts.empty());
        String output = FullRenderProgress.describeCounts(counts, 1000);
        assertTrue(output.contains("30.0% coverage checked"));
        assertTrue(output.contains("1000 potential tile positions"));
        assertTrue(output.contains("existing deferred: 250"));
        assertTrue(output.contains("rendered: 30, empty: 15"));
        assertFalse(output.contains("ETA"));
        assertFalse(output.contains("remaining"));
    }

    @Test void candidateProgressSurvivesRestartIncludingQueuedWorkFromOlderCheckpoints() throws Exception {
        var seeds = new TileFlags(); for (int x=0;x<10;x++) seeds.setFlag(x, 0, true);
        var saved = new ConfigurationNode(); saved.put("phase", "done");
        saved.put("total", 10); saved.put("retain-seeds", true); saved.put("tiles", seeds.save());
        var inventory = new RenderInventory(saved);
        var order = new FullRenderOrder(); order.start("surface");
        int inFlight = 0;
        for (int i=0;i<4;i++) if(order.next("surface", inventory, (x,y)->x%2==0, 1)!=null) inFlight++;
        var before = FullRenderProgress.missing(inventory.total(), inventory.remainingSeeds(), order.deferredCount("surface"), inFlight, 0);
        inventory = new RenderInventory(inventory.save()); order = new FullRenderOrder(order.save());
        // On restore, in-flight work lives in the persisted queue, not the transient in-flight set.
        var after = FullRenderProgress.missing(inventory.total(), inventory.remainingSeeds(), order.deferredCount("surface"), inFlight, 0);
        assertEquals(before, after);
        assertEquals(4, after.checked()); assertEquals(2, after.existing());
        assertEquals(0, after.missingProcessed());
    }

    @Test void activeWorkersCannotProduceNegativeCountsOrFinishRefreshEarly() {
        var counts = FullRenderProgress.missing(100, 20, 75, 5, 5);
        assertEquals(0, counts.rendered()); assertEquals(0, counts.empty());
        assertEquals(95, FullRenderProgress.refreshed(100, 0, 5));
        assertEquals(100, FullRenderProgress.refreshed(100, 0, 0));
    }
}
