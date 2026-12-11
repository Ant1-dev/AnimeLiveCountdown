package com.Toine.animeCountdownBackend.services.notifications;

import com.Toine.animeCountdownBackend.models.postgreEntities.GuestDeviceEntity;
import com.Toine.animeCountdownBackend.repositories.GuestDeviceRepository;
import com.Toine.animeCountdownBackend.repositories.PushSubscriptionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class GuestDeviceServiceTest {

    private static final String ENDPOINT = "https://fcm.googleapis.com/fcm/send/abc";
    private static final String OTHER_ENDPOINT = "https://fcm.googleapis.com/fcm/send/def";

    private GuestDeviceRepository devices;
    private PushSubscriptionRepository subscriptions;
    private GuestDeviceService service;

    @BeforeEach
    void setUp() {
        devices = mock(GuestDeviceRepository.class);
        subscriptions = mock(PushSubscriptionRepository.class);
        when(devices.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(devices.findByTokenHash(any())).thenReturn(Optional.empty());
        when(devices.findByEndpoint(any())).thenReturn(Optional.empty());
        service = new GuestDeviceService(devices, subscriptions);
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
}
