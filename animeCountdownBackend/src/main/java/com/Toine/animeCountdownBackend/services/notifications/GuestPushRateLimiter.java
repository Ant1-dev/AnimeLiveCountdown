package com.Toine.animeCountdownBackend.services.notifications;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory fixed-window limits for the public guest push endpoints (per IP for registration, per
 * device for test pushes). One backend instance, so memory is enough; limits reset on restart.
 */
@Component
public class GuestPushRateLimiter {
    private static final int PRUNE_ABOVE = 10_000;

    private record Window(Instant start, int count) {
    }

    private final Clock clock;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    @Autowired
    public GuestPushRateLimiter() {
        this(Clock.systemUTC());
    }

    GuestPushRateLimiter(Clock clock) {
        this.clock = clock;
    }

    /** Counts one request in {@code bucket}; false once it is past {@code limit} in the window. */
    public boolean allow(String bucket, int limit, Duration window) {
        Instant now = clock.instant();
        if (windows.size() > PRUNE_ABOVE) {
            windows.values().removeIf(w -> w.start().plus(window).isBefore(now));
        }
        Window updated = windows.compute(bucket, (key, w) ->
                w == null || !now.isBefore(w.start().plus(window)) ? new Window(now, 1) : new Window(w.start(), w.count() + 1));
        return updated.count() <= limit;
    }
}
