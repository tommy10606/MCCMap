package org.dynmap;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class RenderProgressTest {
    @Test void countersDistinguishExactRefreshFromEstimatedCoverage() {
        assertEquals("25.0% (25 / 100 existing tiles processed)", RenderProgress.describe(25,100,true));
        assertEquals("0 existing tiles to refresh", RenderProgress.describe(0,0,true));
        assertEquals("55 base tiles processed", RenderProgress.describe(55,0,false));
        assertEquals("~99.9% (120 / ~100 base tiles)", RenderProgress.describe(120,100,false));
    }
}
