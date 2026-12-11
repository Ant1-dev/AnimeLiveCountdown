package com.Toine.animeCountdownBackend.services.notifications;

import com.Toine.animeCountdownBackend.models.postgreEntities.GuestDeviceEntity;
import com.Toine.animeCountdownBackend.models.postgreEntities.GuestReminderEntity;
import com.Toine.animeCountdownBackend.repositories.GuestDeviceRepository;
import com.Toine.animeCountdownBackend.repositories.GuestPushSentRepository;
import com.Toine.animeCountdownBackend.repositories.GuestReminderRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Guest push tables against the real database. Each test is rolled back. Media IDs are far above
 * AniList's range.
 */
@SpringBootTest(properties = {
        "app.sync.airing.initial-delay=PT10H",
        "app.sync.upcoming.initial-delay=PT10H",
        "app.sync.just-aired.initial-delay=PT10H",
        "app.sync.media-info.initial-delay=PT10H",
        "app.sync.release-times.initial-delay=PT10H",
        "app.notifications.enabled=false",
        "app.anilist.client-id=test-client",
        "app.anilist.client-secret=test-secret"
})
@Transactional
class GuestPushIntegrationTest {
    private static final long SHOW = 9_000_000_101L;

    @Autowired private GuestDeviceRepository devices;
    @Autowired private GuestReminderRepository reminders;
    @Autowired private GuestPushSentRepository sent;
    @Autowired private JdbcTemplate jdbc;

    private GuestDeviceEntity device(String suffix) {
        GuestDeviceEntity d = new GuestDeviceEntity();
        d.setTokenHash(GuestDeviceService.hash("it-" + suffix));
        d.setEndpoint("https://fcm.googleapis.com/fcm/send/it-" + suffix);
        d.setP256dh("p");
        d.setAuth("a");
        return devices.saveAndFlush(d);
    }

    @Test
    void insertIfAbsentDedupes() {
        GuestDeviceEntity d = device("dedupe");
        Instant now = Instant.parse("2026-12-11T12:00:00Z");

        assertEquals(1, sent.insertIfAbsent(d.getId(), SHOW, 3, "EPISODE", now));
        assertEquals(0, sent.insertIfAbsent(d.getId(), SHOW, 3, "EPISODE", now));
        assertEquals(1, sent.insertIfAbsent(d.getId(), SHOW, 3, "EPISODE_SUB", now));
    }

    @Test
    void deletingDeviceCascadesRemindersAndSent() {
        GuestDeviceEntity d = device("cascade");
        GuestReminderEntity r = new GuestReminderEntity();
        r.setDevice(d);
        r.setMediaId(SHOW);
        reminders.saveAndFlush(r);
        sent.insertIfAbsent(d.getId(), SHOW, 1, "EPISODE", Instant.now());

        jdbc.update("DELETE FROM guest_device WHERE id = ?", d.getId());

        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM guest_reminder WHERE device_id = ?", Integer.class, d.getId()));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM guest_push_sent WHERE device_id = ?", Integer.class, d.getId()));
    }

    @Test
    void rowLevelSecurityIsOn() {
        assertEquals(3, jdbc.queryForObject("""
                SELECT count(*) FROM pg_class
                WHERE relname IN ('guest_device', 'guest_reminder', 'guest_push_sent') AND relrowsecurity
                """, Integer.class));
    }
}
