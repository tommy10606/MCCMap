package org.dynmap.bukkit.overlays;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.function.Consumer;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/** Only the overlay thread collects requests. One worker reads private player files. */
final class RegionPlayerNames implements AutoCloseable {
    private record Entry(String name, long loadedAt) {}
    private final ConcurrentHashMap<UUID, Entry> cache = new ConcurrentHashMap<>();
    private final Set<UUID> referenced = new HashSet<>();
    private final Set<UUID> missing = new HashSet<>();
    private final Function<UUID, String> readName;
    private final Clock clock;
    private final RetrySchedule schedule;
    private long retryAfter = Long.MIN_VALUE;

    record RetrySchedule(LocalTime time, int hours) {
        static RetrySchedule parse(String mode, String time, String hours, Consumer<String> warn) {
            if ("boot-only".equalsIgnoreCase(mode.trim())) return new RetrySchedule(LocalTime.MIN, 0);
            try {
                if ("scheduled".equalsIgnoreCase(mode.trim()) && time.trim().matches("[0-9]{2}:[0-9]{2}")) {
                    int interval = Integer.parseInt(hours.trim());
                    if (interval > 0) return new RetrySchedule(LocalTime.parse(time.trim()), interval);
                }
            } catch (DateTimeParseException | NumberFormatException ignored) {
                // Report invalid settings once when the overlay starts.
            }
            warn.accept("Invalid worldguard-regions name retry settings. Using daily retries at 03:00.");
            return new RetrySchedule(LocalTime.of(3, 0), 24);
        }

        // Anchor to local wall time so daily retries stay at the same hour across DST.
        long latestSlot(Clock clock) {
            if (hours == 0) return Long.MIN_VALUE;
            var now = clock.instant().atZone(clock.getZone());
            var anchor = LocalDateTime.of(1970, 1, 1, time.getHour(), time.getMinute());
            long elapsed = ChronoUnit.MINUTES.between(anchor, now.toLocalDateTime());
            var slot = anchor.plusHours(Math.floorDiv(elapsed, 60L * hours) * hours);
            var zone = clock.getZone();
            var transition = zone.getRules().getTransition(slot);
            if (transition != null && transition.isGap()) return transition.getInstant().toEpochMilli();
            return slot.atZone(zone).toInstant().toEpochMilli();
        }
    }
    private final AtomicBoolean busy = new AtomicBoolean();
    private final java.util.concurrent.ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        var thread = new Thread(task, "MCCMap region names");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });

    RegionPlayerNames(Function<UUID, String> readName, Clock clock, RetrySchedule schedule) {
        this.readName = readName;
        this.clock = clock;
        this.schedule = schedule;
    }

    void beginRefresh() {
        retryAfter = schedule.latestSlot(clock);
        referenced.clear();
        missing.clear();
    }

    void online(UUID id, String name) {
        cache.put(id, new Entry(name, clock.millis()));
    }

    String lookup(UUID id) {
        referenced.add(id);
        Entry entry = cache.get(id);
        if (entry == null || (entry.name() == null
                && entry.loadedAt() < retryAfter)) {
            missing.add(id);
        }
        return entry == null ? null : entry.name();
    }

    void finishRefresh() {
        cache.keySet().retainAll(referenced);
        if (missing.isEmpty() || !busy.compareAndSet(false, true)) return;
        var batch = Set.copyOf(missing);
        worker.execute(() -> {
            try {
                for (UUID id : batch) {
                    if (Thread.currentThread().isInterrupted()) break;
                    Entry before = cache.get(id);
                    if (before != null && before.name() != null) continue;
                    String name = readName.apply(id);
                    var result = new Entry(name, clock.millis());
                    // An online name observed while reading the file always wins.
                    if (before == null) cache.putIfAbsent(id, result);
                    else cache.replace(id, before, result);
                }
            } finally {
                busy.set(false);
            }
        });
    }

    @Override public void close() {
        worker.shutdownNow();
    }
}
