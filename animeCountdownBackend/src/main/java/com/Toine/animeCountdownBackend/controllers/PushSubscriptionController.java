package com.Toine.animeCountdownBackend.controllers;

import com.Toine.animeCountdownBackend.components.CurrentUser;
import com.Toine.animeCountdownBackend.models.postgreEntities.PushSubscriptionEntity;
import com.Toine.animeCountdownBackend.models.postgreEntities.UserEntity;
import com.Toine.animeCountdownBackend.repositories.GuestDeviceRepository;
import com.Toine.animeCountdownBackend.repositories.PushSubscriptionRepository;
import com.Toine.animeCountdownBackend.services.notifications.GuestDeviceService;
import com.Toine.animeCountdownBackend.repositories.UserRepository;
import com.Toine.animeCountdownBackend.services.notifications.PushMessage;
import com.Toine.animeCountdownBackend.services.notifications.WebPushService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/** Browser push subscriptions for the signed-in user. */
@RestController
@RequestMapping("/api/auth/push")
public class PushSubscriptionController {

    /** The browser's PushSubscription.toJSON(). */
    public record SubscriptionRequest(String endpoint, Long expirationTime, Keys keys) {
        public record Keys(String p256dh, String auth) {
        }
    }

    public record EndpointRequest(String endpoint) {
    }

    private final PushSubscriptionRepository subscriptionRepository;
    private final UserRepository userRepository;
    private final WebPushService webPushService;
    private final GuestDeviceRepository guestDeviceRepository;
    private final GuestDeviceService guestDeviceService;

    public PushSubscriptionController(PushSubscriptionRepository subscriptionRepository, UserRepository userRepository,
                                      WebPushService webPushService, GuestDeviceRepository guestDeviceRepository,
                                      GuestDeviceService guestDeviceService) {
        this.subscriptionRepository = subscriptionRepository;
        this.userRepository = userRepository;
        this.webPushService = webPushService;
        this.guestDeviceRepository = guestDeviceRepository;
        this.guestDeviceService = guestDeviceService;
    }

    @PostMapping("/subscribe")
    public ResponseEntity<?> subscribe(@RequestBody SubscriptionRequest request) {
        UserEntity user = CurrentUser.get();
        if (user == null) {
            return ResponseEntity.status(401).build();
        }
        if (!webPushService.isEnabled()) {
            return ResponseEntity.status(503).body(Map.of("error", "Browser push is not configured"));
        }
        String error = validate(request);
        if (error != null) {
            return ResponseEntity.badRequest().body(Map.of("error", error));
        }

        // Upsert by endpoint: the same browser may re-subscribe or switch accounts
        PushSubscriptionEntity subscription = subscriptionRepository.findByEndpoint(request.endpoint())
                .orElseGet(PushSubscriptionEntity::new);
        subscription.setUser(userRepository.getReferenceById(user.getId()));
        subscription.setEndpoint(request.endpoint());
        subscription.setP256dh(request.keys().p256dh());
        subscription.setAuth(request.keys().auth());
        subscription.setExpirationTime(request.expirationTime() == null ? null : Instant.ofEpochMilli(request.expirationTime()));
        subscriptionRepository.save(subscription);
        // This browser is signed in now: stop pushing to it as a device without an account
        guestDeviceRepository.deleteByEndpoint(request.endpoint());
        return ResponseEntity.ok(Map.of("subscribed", true));
    }

    /** Moves this browser's reminders without an account (sent as X-Device-Key) into the account. */
    @PostMapping("/claim-device")
    public ResponseEntity<?> claimDevice(@RequestHeader(value = "X-Device-Key", required = false) String key) {
        UserEntity user = CurrentUser.get();
        if (user == null) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(Map.of("claimed", guestDeviceService.claim(user.getId(), key)));
    }

    @PostMapping("/unsubscribe")
    public ResponseEntity<Void> unsubscribe(@RequestBody EndpointRequest request) {
        UserEntity user = CurrentUser.get();
        if (user == null) {
            return ResponseEntity.status(401).build();
        }
        if (request.endpoint() != null) {
            subscriptionRepository.deleteByUserAndEndpoint(user.getId(), request.endpoint());
        }
        return ResponseEntity.noContent().build();
    }

    /** Sends a test notification to every device the user has subscribed. */
    @PostMapping("/test")
    public ResponseEntity<?> test() {
        UserEntity user = CurrentUser.get();
        if (user == null) {
            return ResponseEntity.status(401).build();
        }
        if (!webPushService.isEnabled()) {
            return ResponseEntity.status(503).body(Map.of("error", "Browser push is not configured"));
        }
        int sent = webPushService.sendToUser(user.getId(),
                new PushMessage("Test notification", "Episode reminders will look like this.", "/notifications",
                        null, "test"),
                Duration.ofMinutes(10));
        return ResponseEntity.ok(Map.of("sent", sent));
    }

    private String validate(SubscriptionRequest request) {
        return webPushService.subscriptionError(request.endpoint(),
                request.keys() == null ? null : request.keys().p256dh(),
                request.keys() == null ? null : request.keys().auth());
    }
}
