package com.Toine.animeCountdownBackend.services.notifications;

import com.Toine.animeCountdownBackend.components.FollowEnsurer;
import com.Toine.animeCountdownBackend.models.postgreEntities.*;
import com.Toine.animeCountdownBackend.repositories.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class GuestDeviceServiceTest {

    private static final String ENDPOINT = "https://fcm.googleapis.com/fcm/send/abc";
    private static final String OTHER_ENDPOINT = "https://fcm.googleapis.com/fcm/send/def";

    private GuestDeviceRepository devices;
    private PushSubscriptionRepository subscriptions;
    private GuestReminderRepository guestReminders;
    private ReminderRepository userReminders;
    private MediaRepository media;
    private UserRepository users;
    private FollowEnsurer follows;
    private GuestDeviceService service;

    @BeforeEach
    void setUp() {
        devices = mock(GuestDeviceRepository.class);
        subscriptions = mock(PushSubscriptionRepository.class);
        when(devices.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(devices.findByTokenHash(any())).thenReturn(Optional.empty());
        when(devices.findByEndpoint(any())).thenReturn(Optional.empty());
        guestReminders = mock(GuestReminderRepository.class);
        userReminders = mock(ReminderRepository.class);
        media = mock(MediaRepository.class);
        users = mock(UserRepository.class);
        follows = mock(FollowEnsurer.class);
        when(subscriptions.findByEndpoint(any())).thenReturn(Optional.empty());
        when(userReminders.findByUser_IdAndMediaId(any(), any())).thenReturn(Optional.empty());
        service = new GuestDeviceService(devices, subscriptions, guestReminders, userReminders, media, users, follows);
    }

    private static GuestDeviceEntity device(long id, String endpoint, String key) {
        GuestDeviceEntity d = new GuestDeviceEntity();
        d.setId(id);
        d.setEndpoint(endpoint);
        d.setTokenHash(GuestDeviceService.hash(key));
        d.setP256dh("old-p");
        d.setAuth("old-a");
        return d;
    }

    @Test
    void newEndpointGetsDeviceAndKey() {
        GuestDeviceService.Registration r = service.register(null, ENDPOINT, "p", "a", null);

        assertNotNull(r.newKey());
        assertEquals(GuestDeviceService.hash(r.newKey()), r.device().getTokenHash());
        assertEquals(64, r.device().getTokenHash().length());
        assertEquals(ENDPOINT, r.device().getEndpoint());
        assertNotEquals(r.newKey(), service.register(null, OTHER_ENDPOINT, "p", "a", null).newKey());
    }

    @Test
    void validKeyRefreshesWithoutNewKey() {
        GuestDeviceEntity existing = device(5L, ENDPOINT, "secret");
        when(devices.findByTokenHash(GuestDeviceService.hash("secret"))).thenReturn(Optional.of(existing));

        GuestDeviceService.Registration r = service.register("secret", ENDPOINT, "new-p", "new-a", null);

        assertNull(r.newKey());
        assertSame(existing, r.device());
        assertEquals("new-p", existing.getP256dh());
        assertEquals(GuestDeviceService.hash("secret"), existing.getTokenHash());
    }

    @Test
    void lostKeyKnownEndpointReissuesKeyForSameDevice() {
        GuestDeviceEntity existing = device(5L, ENDPOINT, "forgotten");
        when(devices.findByEndpoint(ENDPOINT)).thenReturn(Optional.of(existing));

        GuestDeviceService.Registration r = service.register(null, ENDPOINT, "p", "a", null);

        assertNotNull(r.newKey());
        assertSame(existing, r.device());
        assertEquals(GuestDeviceService.hash(r.newKey()), existing.getTokenHash());
    }

    @Test
    void validKeyNewEndpointMovesDevice() {
        GuestDeviceEntity existing = device(5L, ENDPOINT, "secret");
        GuestDeviceEntity stale = device(6L, OTHER_ENDPOINT, "someone");
        when(devices.findByTokenHash(GuestDeviceService.hash("secret"))).thenReturn(Optional.of(existing));
        when(devices.findByEndpoint(OTHER_ENDPOINT)).thenReturn(Optional.of(stale));

        GuestDeviceService.Registration r = service.register("secret", OTHER_ENDPOINT, "p", "a", null);

        assertNull(r.newKey());
        assertEquals(OTHER_ENDPOINT, existing.getEndpoint());
        verify(devices).delete(stale);
        verify(devices).flush();
    }

    @Test
    void registerTakesEndpointFromSignedInSubscription() {
        service.register(null, ENDPOINT, "p", "a", null);
        verify(subscriptions).deleteByEndpoint(ENDPOINT);
    }

    @Test
    void blankKeyDoesNotAuthenticate() {
        assertTrue(service.authenticate(null).isEmpty());
        assertTrue(service.authenticate("  ").isEmpty());
        verify(devices, never()).findByTokenHash(any());
    }

    @Test
    void validKeyAuthenticatesAndMarksSeen() {
        GuestDeviceEntity existing = device(5L, ENDPOINT, "secret");
        when(devices.findByTokenHash(GuestDeviceService.hash("secret"))).thenReturn(Optional.of(existing));

        assertSame(existing, service.authenticate("secret").orElseThrow());
        assertNotNull(existing.getLastSeenAt());
    }

    // --- claim on sign-in ---

    private UserEntity user;

    private GuestDeviceEntity claimable(long... showIds) {
        GuestDeviceEntity d = device(5L, ENDPOINT, "secret");
        when(devices.findByTokenHash(GuestDeviceService.hash("secret"))).thenReturn(Optional.of(d));
        when(devices.findByEndpoint(ENDPOINT)).thenReturn(Optional.of(d));
        when(devices.lockById(5L)).thenReturn(Optional.of(d));
        List<GuestReminderEntity> list = new java.util.ArrayList<>();
        for (long id : showIds) {
            GuestReminderEntity r = new GuestReminderEntity();
            r.setDevice(d);
            r.setMediaId(id);
            r.setLeadMinutes(15);
            r.setReleaseType(ReminderEntity.TYPE_SUB);
            list.add(r);
        }
        when(guestReminders.findByDevice_IdOrderByCreatedAtDesc(5L)).thenReturn(list);
        user = new UserEntity();
        user.setId(42L);
        when(users.getReferenceById(42L)).thenReturn(user);
        return d;
    }

    private static MediaEntity show(long id) {
        MediaEntity m = new MediaEntity();
        m.setId(id);
        return m;
    }

    @Test
    void claimMovesRemindersFollowsAndSubscription() {
        GuestDeviceEntity d = claimable(10L);
        when(media.findById(10L)).thenReturn(Optional.of(show(10L)));

        assertEquals(1, service.claim(42L, "secret"));

        verify(userReminders).save(argThat(r -> r.getMediaId() == 10L && r.getLeadMinutes() == 15
                && ReminderEntity.TYPE_SUB.equals(r.getReleaseType()) && r.isPushEnabled() && !r.isDiscordEnabled()
                && r.getUser() == user));
        verify(follows).ensure(eq(user), argThat(m -> m.getId() == 10L));
        verify(subscriptions).save(argThat(s -> ENDPOINT.equals(s.getEndpoint()) && s.getUser() == user
                && "old-p".equals(s.getP256dh())));
        verify(devices).delete(d);
    }

    @Test
    void claimKeepsExistingUserReminder() {
        claimable(10L);
        when(media.findById(10L)).thenReturn(Optional.of(show(10L)));
        ReminderEntity mine = new ReminderEntity();
        mine.setLeadMinutes(60);
        when(userReminders.findByUser_IdAndMediaId(42L, 10L)).thenReturn(Optional.of(mine));

        assertEquals(0, service.claim(42L, "secret"));

        verify(userReminders, never()).save(any());
        assertEquals(60, mine.getLeadMinutes());
    }

    @Test
    void claimSkipsPrunedShow() {
        GuestDeviceEntity d = claimable(10L, 11L);
        when(media.findById(10L)).thenReturn(Optional.empty());
        when(media.findById(11L)).thenReturn(Optional.of(show(11L)));

        assertEquals(1, service.claim(42L, "secret"));

        verify(userReminders, times(1)).save(any());
        verify(subscriptions).save(any());
        verify(devices).delete(d);
    }

    @Test
    void claimUnknownKeyIsNoOp() {
        assertEquals(0, service.claim(42L, "nobody"));
        assertEquals(0, service.claim(42L, null));
        verify(userReminders, never()).save(any());
        verify(subscriptions, never()).save(any());
        verify(devices, never()).delete(any());
    }

    @Test
    void claimByEndpointMovesReminders() {
        GuestDeviceEntity d = claimable(10L);
        when(media.findById(10L)).thenReturn(Optional.of(show(10L)));

        assertEquals(1, service.claimByEndpoint(42L, ENDPOINT));

        verify(userReminders).save(any());
        verify(devices).delete(d);
    }

    @Test
    void claimOfADeviceAnotherClaimJustTookIsNoOp() {
        claimable(10L);
        when(devices.lockById(5L)).thenReturn(Optional.empty()); // deleted while we waited for the lock

        assertEquals(0, service.claim(42L, "secret"));
        verify(userReminders, never()).save(any());
        verify(subscriptions, never()).save(any());
    }
}
