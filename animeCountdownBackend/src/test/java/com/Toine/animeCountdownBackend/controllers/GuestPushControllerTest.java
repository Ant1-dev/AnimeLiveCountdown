package com.Toine.animeCountdownBackend.controllers;

import com.Toine.animeCountdownBackend.models.postgreEntities.GuestDeviceEntity;
import com.Toine.animeCountdownBackend.models.postgreEntities.GuestReminderEntity;
import com.Toine.animeCountdownBackend.models.postgreEntities.MediaEntity;
import com.Toine.animeCountdownBackend.repositories.GuestDeviceRepository;
import com.Toine.animeCountdownBackend.repositories.GuestReminderRepository;
import com.Toine.animeCountdownBackend.repositories.MediaRepository;
import com.Toine.animeCountdownBackend.services.notifications.GuestDeviceService;
import com.Toine.animeCountdownBackend.services.notifications.GuestPushRateLimiter;
import org.springframework.mock.web.MockHttpServletRequest;
import com.Toine.animeCountdownBackend.services.notifications.WebPushService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.*;

class GuestPushControllerTest {

    private GuestDeviceService deviceService;
    private GuestReminderRepository reminders;
    private GuestDeviceRepository devices;
    private MediaRepository media;
    private WebPushService push;
    private GuestPushController controller;
    private GuestDeviceEntity device;
    private GuestPushRateLimiter limiter;
    private final MockHttpServletRequest http = new MockHttpServletRequest();

    @BeforeEach
    void setUp() {
        deviceService = mock(GuestDeviceService.class);
        reminders = mock(GuestReminderRepository.class);
        devices = mock(GuestDeviceRepository.class);
        media = mock(MediaRepository.class);
        push = mock(WebPushService.class);
        when(push.isEnabled()).thenReturn(true);
        limiter = mock(GuestPushRateLimiter.class);
        when(limiter.allow(any(), anyInt(), any())).thenReturn(true);
        http.setRemoteAddr("203.0.113.9");
        controller = new GuestPushController(deviceService, reminders, devices, media, push, limiter);
        device = new GuestDeviceEntity();
        device.setId(5L);
        when(deviceService.authenticate("key")).thenReturn(Optional.of(device));
        when(deviceService.authenticate(null)).thenReturn(Optional.empty());
        when(reminders.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private static PushSubscriptionController.SubscriptionRequest sub(String endpoint) {
        return new PushSubscriptionController.SubscriptionRequest(endpoint, null,
                new PushSubscriptionController.SubscriptionRequest.Keys("p", "a"));
    }

    @Test
    void deviceRejectsUnsupportedHost() {
        when(push.subscriptionError("https://evil.example/x", "p", "a")).thenReturn("Unsupported push service");
        assertEquals(400, controller.device(null, sub("https://evil.example/x"), http).getStatusCode().value());
        verifyNoInteractions(deviceService);
    }

    @Test
    void deviceIs503WhenPushIsOff() {
        when(push.isEnabled()).thenReturn(false);
        assertEquals(503, controller.device(null, sub("https://fcm.googleapis.com/fcm/send/a"), http).getStatusCode().value());
    }

    @Test
    void remindersNeedDeviceKey() {
        assertEquals(401, controller.list(null).getStatusCode().value());
        assertEquals(401, controller.save(null, 10L, new GuestPushController.GuestReminderRequest(0, "JAPAN")).getStatusCode().value());
        assertEquals(401, controller.delete(null, 10L).getStatusCode().value());
        assertEquals(401, controller.test(null).getStatusCode().value());
    }

    @Test
    void saveRejectsLeadOver1440() {
        assertEquals(400, controller.save("key", 10L, new GuestPushController.GuestReminderRequest(1441, null)).getStatusCode().value());
        assertEquals(400, controller.save("key", 10L, new GuestPushController.GuestReminderRequest(0, "RAW")).getStatusCode().value());
    }

    @Test
    void saveUnknownShowIs404() {
        when(media.findById(10L)).thenReturn(Optional.empty());
        assertEquals(404, controller.save("key", 10L, new GuestPushController.GuestReminderRequest(0, null)).getStatusCode().value());
    }

    @Test
    void saveOverCapIs409() {
        when(media.findById(10L)).thenReturn(Optional.of(new MediaEntity()));
        when(reminders.findByDevice_IdAndMediaId(5L, 10L)).thenReturn(Optional.empty());
        when(reminders.countByDevice_Id(5L)).thenReturn(200L);
        assertEquals(409, controller.save("key", 10L, new GuestPushController.GuestReminderRequest(0, null)).getStatusCode().value());
        verify(reminders, never()).save(any());
    }

    @Test
    void saveExistingAtCapUpdates() {
        when(media.findById(10L)).thenReturn(Optional.of(new MediaEntity()));
        GuestReminderEntity existing = new GuestReminderEntity();
        existing.setMediaId(10L);
        when(reminders.findByDevice_IdAndMediaId(5L, 10L)).thenReturn(Optional.of(existing));
        when(reminders.countByDevice_Id(5L)).thenReturn(200L);

        assertEquals(200, controller.save("key", 10L, new GuestPushController.GuestReminderRequest(30, "sub")).getStatusCode().value());
        assertEquals(30, existing.getLeadMinutes());
        assertEquals("SUB", existing.getReleaseType());
    }

    @Test
    void deleteIs204() {
        assertEquals(204, controller.delete("key", 10L).getStatusCode().value());
        verify(reminders).deleteByDeviceAndMedia(5L, 10L);
    }

    @Test
    void deviceIs429WhenRateLimited() {
        when(limiter.allow(startsWith("device:203.0.113.9"), anyInt(), any())).thenReturn(false);
        assertEquals(429, controller.device(null, sub("https://fcm.googleapis.com/fcm/send/a"), http).getStatusCode().value());
        verifyNoInteractions(deviceService);
    }

    @Test
    void testIs429WhenRateLimited() {
        when(limiter.allow(startsWith("test:5"), anyInt(), any())).thenReturn(false);
        assertEquals(429, controller.test("key").getStatusCode().value());
        verify(push, never()).sendTo(any(), any(), any(), any(), any());
    }
}
