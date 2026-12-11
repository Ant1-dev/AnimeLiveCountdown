package com.Toine.animeCountdownBackend.services.notifications;

import com.Toine.animeCountdownBackend.models.postgreEntities.GuestDeviceEntity;
import com.Toine.animeCountdownBackend.models.postgreEntities.NotificationEntity;
import com.Toine.animeCountdownBackend.models.postgreEntities.ReminderEntity;
import com.Toine.animeCountdownBackend.repositories.GuestDeviceRepository;
import com.Toine.animeCountdownBackend.repositories.GuestPushSentRepository;
import com.Toine.animeCountdownBackend.repositories.GuestReminderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GuestReminderDispatchServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-20T14:45:00Z");

    private GuestReminderRepository reminders;
    private GuestPushSentRepository sent;
    private GuestDeviceRepository devices;
    private WebPushService push;
    private GuestReminderDispatchService service;

    @BeforeEach
    void setUp() {
        reminders = mock(GuestReminderRepository.class);
        sent = mock(GuestPushSentRepository.class);
        devices = mock(GuestDeviceRepository.class);
        push = mock(WebPushService.class);
        when(push.isEnabled()).thenReturn(true);
        when(reminders.findCandidates(any(), any())).thenReturn(List.of());
        when(reminders.findReleaseCandidates(any(), any())).thenReturn(List.of());
        service = new GuestReminderDispatchService(reminders, sent, devices, push,
                Duration.ofSeconds(30), Duration.ofMinutes(15), 2);
    }

    private static ReminderCandidate japan(long deviceId, int lead, Instant airs) {
        return new ReminderCandidate(deviceId, 10L, lead, true, false, airs, 5, "Frieren", "Sousou no Frieren", null);
    }

    private GuestDeviceEntity device(long id) {
        GuestDeviceEntity d = new GuestDeviceEntity();
        d.setId(id);
        d.setEndpoint("https://fcm.googleapis.com/fcm/send/" + id);
        d.setP256dh("p" + id);
        d.setAuth("a" + id);
        when(devices.findById(id)).thenReturn(Optional.of(d));
        return d;
    }

    @Test
    void sendsDueGuestReminderOnce() {
        GuestDeviceEntity d = device(1L);
        when(reminders.findCandidates(any(), any())).thenReturn(List.of(japan(1L, 0, NOW)));
        when(sent.insertIfAbsent(1L, 10L, 5, NotificationEntity.KIND_EPISODE, NOW)).thenReturn(1, 0);
        when(push.sendTo(any(), any(), any(), any(), any())).thenReturn(WebPushService.Result.SENT);

        assertEquals(1, service.dispatchDue(NOW));
        assertEquals(0, service.dispatchDue(NOW));

        verify(push, times(1)).sendTo(eq(d.getEndpoint()), eq("p1"), eq("a1"),
                argThat(m -> "m10e5".equals(m.tag())), any());
        assertNotNull(d.getLastSuccessAt());
    }

    @Test
    void notDueIsSkipped() {
        when(reminders.findCandidates(any(), any())).thenReturn(List.of(japan(1L, 0, NOW.plus(Duration.ofMinutes(10)))));

        assertEquals(0, service.dispatchDue(NOW));
        verifyNoInteractions(sent);
    }

    @Test
    void subReleaseUsesSubKind() {
        device(1L);
        ReminderCandidate sub = new ReminderCandidate(1L, 10L, 0, true, false, NOW, null, 5,
                "Frieren", "Sousou no Frieren", null, ReminderEntity.TYPE_SUB, null);
        when(reminders.findReleaseCandidates(any(), any())).thenReturn(List.of(sub));
        when(sent.insertIfAbsent(anyLong(), anyLong(), anyInt(), any(), any())).thenReturn(1);
        when(push.sendTo(any(), any(), any(), any(), any())).thenReturn(WebPushService.Result.SENT);

        assertEquals(1, service.dispatchDue(NOW));
        verify(sent).insertIfAbsent(1L, 10L, 5, NotificationEntity.KIND_EPISODE_SUB, NOW);
        verify(push).sendTo(any(), any(), any(), argThat(m -> "m10e5s".equals(m.tag())), any());
    }

    @Test
    void goneDeviceIsDeletedAndOthersStillSent() {
        GuestDeviceEntity gone = device(1L);
        device(2L);
        when(reminders.findCandidates(any(), any())).thenReturn(List.of(japan(1L, 0, NOW), japan(2L, 0, NOW)));
        when(sent.insertIfAbsent(anyLong(), anyLong(), anyInt(), any(), any())).thenReturn(1);
        when(push.sendTo(eq(gone.getEndpoint()), any(), any(), any(), any())).thenReturn(WebPushService.Result.GONE);
        when(push.sendTo(eq("https://fcm.googleapis.com/fcm/send/2"), any(), any(), any(), any()))
                .thenReturn(WebPushService.Result.SENT);

        assertEquals(2, service.dispatchDue(NOW));

        verify(devices).delete(gone);
        verify(push, times(2)).sendTo(any(), any(), any(), any(), any());
    }

    @Test
    void oneFailureDoesNotStopTheRest() {
        device(2L);
        when(reminders.findCandidates(any(), any())).thenReturn(List.of(japan(1L, 0, NOW), japan(2L, 0, NOW)));
        when(sent.insertIfAbsent(eq(1L), anyLong(), anyInt(), any(), any())).thenThrow(new RuntimeException("db"));
        when(sent.insertIfAbsent(eq(2L), anyLong(), anyInt(), any(), any())).thenReturn(1);
        when(push.sendTo(any(), any(), any(), any(), any())).thenReturn(WebPushService.Result.SENT);

        assertEquals(1, service.dispatchDue(NOW));
    }

    @Test
    void disabledPushSendsNothing() {
        when(push.isEnabled()).thenReturn(false);
        when(reminders.findCandidates(any(), any())).thenReturn(List.of(japan(1L, 0, NOW)));

        assertEquals(0, service.dispatchDue(NOW));
        verifyNoInteractions(sent);
    }

    @Test
    void rejectedDeviceIsDeleted() {
        GuestDeviceEntity bad = device(1L);
        when(reminders.findCandidates(any(), any())).thenReturn(List.of(japan(1L, 0, NOW)));
        when(sent.insertIfAbsent(anyLong(), anyLong(), anyInt(), any(), any())).thenReturn(1);
        when(push.sendTo(any(), any(), any(), any(), any())).thenReturn(WebPushService.Result.REJECTED);

        service.dispatchDue(NOW);

        verify(devices).delete(bad);
    }

    @Test
    void stopsAfterMaxPerRun() {
        device(1L);
        device(2L);
        device(3L);
        when(reminders.findCandidates(any(), any())).thenReturn(List.of(japan(1L, 0, NOW), japan(2L, 0, NOW), japan(3L, 0, NOW)));
        when(sent.insertIfAbsent(anyLong(), anyLong(), anyInt(), any(), any())).thenReturn(1);
        when(push.sendTo(any(), any(), any(), any(), any())).thenReturn(WebPushService.Result.SENT);

        // The third is still due next run (the grace window keeps it), so nothing is lost
        assertEquals(2, service.dispatchDue(NOW));
        verify(sent, never()).insertIfAbsent(eq(3L), anyLong(), anyInt(), any(), any());
    }
}
