package org.dynmap.bukkit.overlays;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RegionPlayerNamesTest {
    private static final RegionPlayerNames.RetrySchedule DAILY =
            new RegionPlayerNames.RetrySchedule(java.time.LocalTime.of(3, 0), 24);

    private static long slot(RegionPlayerNames.RetrySchedule schedule, String local) {
        var now = java.time.LocalDateTime.parse(local).atZone(java.time.ZoneId.of("America/New_York"));
        return schedule.latestSlot(java.time.Clock.fixed(now.toInstant(), now.getZone()));
    }

    @Test void dailyBoundaryTracksLocalTimeAcrossDst() {
        for (var day : java.util.List.of("2026-03-08", "2026-11-01")) {
            long before = slot(DAILY, day + "T00:00");
            long due = slot(DAILY, day + "T03:00");
            assertEquals(day.endsWith("08") ? 23 : 25, TimeUnit.MILLISECONDS.toHours(due - before));
            assertEquals(due, slot(DAILY, day + "T23:59"));
        }
        assertEquals(slot(DAILY, "2026-12-11T03:00"), slot(DAILY, "2026-12-12T02:59:59"));
    }

    @Test void customIntervalBootOnlyAndInvalidSettings() {
        var warnings = new java.util.ArrayList<String>();
        var custom = RegionPlayerNames.RetrySchedule.parse("scheduled", "04:15", "6", warnings::add);
        assertEquals(TimeUnit.HOURS.toMillis(6),
                slot(custom, "2026-12-12T10:15") - slot(custom, "2026-12-12T10:14:59"));
        var boot = RegionPlayerNames.RetrySchedule.parse("boot-only", "", "", warnings::add);
        assertEquals(Long.MIN_VALUE, slot(boot, "2026-12-15T12:00"));
        assertTrue(warnings.isEmpty());
        assertEquals(DAILY, RegionPlayerNames.RetrySchedule.parse("scheduled", "25:60", "24", warnings::add));
        assertEquals(DAILY, RegionPlayerNames.RetrySchedule.parse("scheduled", "03:00", "0", warnings::add));
        assertEquals(2, warnings.size());
    }

    @Test void offlineLookupsAreDeduplicatedAndCachedWithoutBlockingRefresh() throws Exception {
        var id = UUID.randomUUID();
        var calls = new AtomicInteger();
        var worker = new AtomicReference<Thread>();
        var release = new CountDownLatch(1);
        var started = new CountDownLatch(1);
        try (var names = new RegionPlayerNames(uuid -> {
            calls.incrementAndGet();
            worker.set(Thread.currentThread());
            started.countDown();
            try { release.await(5, TimeUnit.SECONDS); }
            catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
            return "Tommy10606";
        }, java.time.Clock.systemUTC(), DAILY)) {
            names.beginRefresh();
            for (int i = 0; i < 1000; i++) assertNull(names.lookup(id));
            names.finishRefresh();
            assertTrue(started.await(5, TimeUnit.SECONDS));
            assertNotSame(Thread.currentThread(), worker.get());
            names.beginRefresh();
            assertNull(names.lookup(id));
            names.finishRefresh();
            release.countDown();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (names.lookup(id) == null && System.nanoTime() < deadline) Thread.sleep(1);
            names.beginRefresh();
            assertEquals("Tommy10606", names.lookup(id));
            names.finishRefresh();
            assertEquals(1, calls.get());
            names.online(id, "NewName");
            assertEquals("NewName", names.lookup(id));
        } finally { release.countDown(); }
    }

    @Test void aLateDiskResultCannotOverwriteAnOnlineName() throws Exception {
        var id = UUID.randomUUID();
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var worker = new AtomicReference<Thread>();
        var names = new RegionPlayerNames(uuid -> {
            worker.set(Thread.currentThread());
            started.countDown();
            try { release.await(5, TimeUnit.SECONDS); }
            catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
            return "OldName";
        }, java.time.Clock.systemUTC(), DAILY);
        try (names) {
            names.beginRefresh();
            assertNull(names.lookup(id));
            names.finishRefresh();
            assertTrue(started.await(5, TimeUnit.SECONDS));
            names.online(id, "CurrentName");
            release.countDown();
        }
        worker.get().join(5000);
        assertEquals("CurrentName", names.lookup(id));
    }
}
