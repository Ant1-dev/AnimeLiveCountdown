package com.Toine.animeCountdownBackend.services.notifications;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GuestPushRateLimiterTest {

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-11T12:00:00Z"));
    private final GuestPushRateLimiter limiter = new GuestPushRateLimiter(new Clock() {
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
    });

    @Test
    void allowsUpToLimitThenBlocks() {
        for (int i = 0; i < 3; i++) {
            assertTrue(limiter.allow("device:1.2.3.4", 3, Duration.ofHours(1)));
        }
        assertFalse(limiter.allow("device:1.2.3.4", 3, Duration.ofHours(1)));
        assertTrue(limiter.allow("device:5.6.7.8", 3, Duration.ofHours(1)));
    }

    @Test
    void windowResets() {
        for (int i = 0; i < 3; i++) {
            limiter.allow("test:7", 3, Duration.ofHours(1));
        }
        assertFalse(limiter.allow("test:7", 3, Duration.ofHours(1)));
        now.set(now.get().plus(Duration.ofMinutes(61)));
        assertTrue(limiter.allow("test:7", 3, Duration.ofHours(1)));
    }
}
