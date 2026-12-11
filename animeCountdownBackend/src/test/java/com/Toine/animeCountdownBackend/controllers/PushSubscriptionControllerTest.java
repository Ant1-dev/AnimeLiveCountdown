package com.Toine.animeCountdownBackend.controllers;

import com.Toine.animeCountdownBackend.models.postgreEntities.UserEntity;
import com.Toine.animeCountdownBackend.repositories.GuestDeviceRepository;
import com.Toine.animeCountdownBackend.repositories.PushSubscriptionRepository;
import com.Toine.animeCountdownBackend.repositories.UserRepository;
import com.Toine.animeCountdownBackend.services.notifications.GuestDeviceService;
import com.Toine.animeCountdownBackend.services.notifications.WebPushService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PushSubscriptionControllerTest {

    private static final String ENDPOINT = "https://fcm.googleapis.com/fcm/send/abc";

    private PushSubscriptionRepository subscriptions;
    private GuestDeviceRepository guestDevices;
    private GuestDeviceService guestDeviceService;
    private WebPushService push;
    private PushSubscriptionController controller;
    private UserEntity user;

    @BeforeEach
    void setUp() {
        subscriptions = mock(PushSubscriptionRepository.class);
        guestDevices = mock(GuestDeviceRepository.class);
        guestDeviceService = mock(GuestDeviceService.class);
        push = mock(WebPushService.class);
        UserRepository users = mock(UserRepository.class);
        when(push.isEnabled()).thenReturn(true);
        when(subscriptions.findByEndpoint(any())).thenReturn(Optional.empty());
        controller = new PushSubscriptionController(subscriptions, users, push, guestDevices, guestDeviceService);
        user = new UserEntity();
        user.setId(42L);
        when(users.getReferenceById(42L)).thenReturn(user);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private void signIn() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }

    @Test
    void subscribeRemovesGuestDeviceWithSameEndpoint() {
        signIn();
        var request = new PushSubscriptionController.SubscriptionRequest(ENDPOINT, null,
                new PushSubscriptionController.SubscriptionRequest.Keys("p", "a"));

        assertEquals(200, controller.subscribe(request).getStatusCode().value());

        verify(guestDevices).deleteByEndpoint(ENDPOINT);
        verify(subscriptions).save(any());
    }

    @Test
    void claimDeviceMovesIntoSignedInAccount() {
        signIn();
        when(guestDeviceService.claim(42L, "secret")).thenReturn(3);

        var response = controller.claimDevice("secret");

        assertEquals(200, response.getStatusCode().value());
        assertEquals(Map.of("claimed", 3), response.getBody());
    }

    @Test
    void claimDeviceNeedsSignIn() {
        assertEquals(401, controller.claimDevice("secret").getStatusCode().value());
        verifyNoInteractions(guestDeviceService);
    }
}
