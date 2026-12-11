package com.Toine.animeCountdownBackend.repositories;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;

/**
 * One row per push sent to a device without an account for (show, episode, kind). Inserting first
 * and sending only when the insert created the row makes the unique key the dedupe.
 */
@Repository
public class GuestPushSentRepository {
    private final JdbcTemplate jdbc;

    public GuestPushSentRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Returns 1 when this push is new, 0 when it was already sent. */
    public int insertIfAbsent(long deviceId, long mediaId, int episode, String kind, Instant sentAt) {
        return jdbc.update("""
                INSERT INTO guest_push_sent (device_id, media_id, episode, kind, sent_at)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, deviceId, mediaId, episode, kind, Timestamp.from(sentAt));
    }

    public int deleteOlderThan(Instant cutoff) {
        return jdbc.update("DELETE FROM guest_push_sent WHERE sent_at < ?", Timestamp.from(cutoff));
    }
}
