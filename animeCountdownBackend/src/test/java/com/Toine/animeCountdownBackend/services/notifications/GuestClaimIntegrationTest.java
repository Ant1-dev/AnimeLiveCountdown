package com.Toine.animeCountdownBackend.services.notifications;

import com.Toine.animeCountdownBackend.models.postgreEntities.*;
import com.Toine.animeCountdownBackend.repositories.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** The sign-in merge against the real database. Each test is rolled back. */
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
class GuestClaimIntegrationTest {
    private static final long SHOW = 9_000_000_201L;

    @Autowired private GuestDeviceService service;
    @Autowired private GuestDeviceRepository devices;
    @Autowired private GuestReminderRepository guestReminders;
    @Autowired private ReminderRepository reminders;
    @Autowired private FavoriteMediaRepository favorites;
    @Autowired private PushSubscriptionRepository subscriptions;
    @Autowired private UserRepository users;
    @Autowired private MediaRepository media;
    @Autowired private JdbcTemplate jdbc;

    private UserEntity user() {
        UserEntity u = new UserEntity();
        u.setEmail("claim-" + UUID.randomUUID() + "@claim.test");
        u.setName("claim");
        return users.save(u);
    }

    private MediaEntity show() {
        MediaEntity m = new MediaEntity();
        m.setId(SHOW);
        m.setTitle_Romaji("Claim test");
        m.setStatus("RELEASING");
        m.setNext_Airing_Episode(3);
        m.setNext_Airing_At(Instant.now().plus(1, ChronoUnit.DAYS));
        return media.saveAndFlush(m);
    }

    private GuestDeviceEntity deviceWithReminder(String endpoint) {
        GuestDeviceEntity d = new GuestDeviceEntity();
        d.setTokenHash(GuestDeviceService.hash("claim-" + endpoint));
        d.setEndpoint(endpoint);
        d.setP256dh("p");
        d.setAuth("a");
        d = devices.saveAndFlush(d);
        GuestReminderEntity r = new GuestReminderEntity();
        r.setDevice(d);
        r.setMediaId(SHOW);
        r.setLeadMinutes(30);
        guestReminders.saveAndFlush(r);
        return d;
    }

    @Test
    void followInsertIsConflictSafeInsideATransaction() {
        UserEntity u = user();
        show();
        assertEquals(1, favorites.insertIfAbsent(u.getId(), SHOW, Instant.now()));
        assertEquals(0, favorites.insertIfAbsent(u.getId(), SHOW, Instant.now()));
        // The transaction is still usable: a failed insert would have aborted it
        assertTrue(favorites.existsByUserIdAndMediaId(u.getId(), SHOW));
    }

    @Test
    void subscribeMergesGuestDeviceIntoAccountEvenWhenAlreadyFollowing() {
        UserEntity u = user();
        show();
        favorites.insertIfAbsent(u.getId(), SHOW, Instant.now()); // the guest follows import got there first
        String endpoint = "https://fcm.googleapis.com/fcm/send/claim-" + UUID.randomUUID();
        GuestDeviceEntity d = deviceWithReminder(endpoint);

        assertEquals(1, service.claimByEndpoint(u.getId(), endpoint));

        ReminderEntity moved = reminders.findByUser_IdAndMediaId(u.getId(), SHOW).orElseThrow();
        assertEquals(30, moved.getLeadMinutes());
        assertTrue(moved.isPushEnabled());
        assertEquals(u.getId(), subscriptions.findByEndpoint(endpoint).orElseThrow().getUser().getId());
        assertTrue(devices.findById(d.getId()).isEmpty());
        // Claiming again (the frontend's claim-device after subscribe) finds nothing and changes nothing
        assertEquals(0, service.claim(u.getId(), "claim-" + endpoint));
    }

    @Test
    void inactiveDevicesAreRemoved() {
        GuestDeviceEntity old = deviceWithReminder("https://fcm.googleapis.com/fcm/send/old-" + UUID.randomUUID());
        GuestDeviceEntity recent = deviceWithReminder("https://fcm.googleapis.com/fcm/send/new-" + UUID.randomUUID());
        jdbc.update("UPDATE guest_device SET created_at = ?, last_seen_at = ?, last_success_at = NULL WHERE id = ?",
                java.sql.Timestamp.from(Instant.now().minus(Duration.ofDays(200))),
                java.sql.Timestamp.from(Instant.now().minus(Duration.ofDays(190))), old.getId());

        devices.deleteInactive(Instant.now().minus(Duration.ofDays(180)));

        // Read the table itself: the JPA cache still holds both entities after a native delete
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM guest_device WHERE id = ?", Integer.class, old.getId()));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM guest_device WHERE id = ?", Integer.class, recent.getId()));
    }
}
