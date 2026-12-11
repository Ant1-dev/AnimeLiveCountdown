package com.Toine.animeCountdownBackend.controllers;

import com.Toine.animeCountdownBackend.models.postgreEntities.GuestDeviceEntity;
import com.Toine.animeCountdownBackend.models.postgreEntities.GuestReminderEntity;
import com.Toine.animeCountdownBackend.models.postgreEntities.ReminderEntity;
import com.Toine.animeCountdownBackend.repositories.GuestDeviceRepository;
import com.Toine.animeCountdownBackend.repositories.GuestReminderRepository;
import com.Toine.animeCountdownBackend.repositories.MediaRepository;
import com.Toine.animeCountdownBackend.services.notifications.GuestDeviceService;
import com.Toine.animeCountdownBackend.services.notifications.GuestPushRateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import com.Toine.animeCountdownBackend.services.notifications.PushMessage;
import com.Toine.animeCountdownBackend.services.notifications.WebPushService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Push reminders for visitors without an account. A browser registers its push subscription and
 * gets a device key, then sends it as X-Device-Key to manage its reminders.
 */
@RestController
@RequestMapping("/api/guest/push")
public class GuestPushController {
    static final String KEY_HEADER = "X-Device-Key";
    /** Registrations per IP per hour: plenty for a household, not for a script minting devices. */
    static final int DEVICE_LIMIT_PER_HOUR = 30;
    /** Test pushes per device per hour. */
    static final int TEST_LIMIT_PER_HOUR = 5;

    public record GuestReminderRequest(Integer leadMinutes, String releaseType) {
    }

    public record GuestReminderDto(Long mediaId, int leadMinutes, String releaseType) {
        static GuestReminderDto of(GuestReminderEntity r) {
            return new GuestReminderDto(r.getMediaId(), r.getLeadMinutes(), r.getReleaseType());
        }
    }

    private final GuestDeviceService deviceService;
    private final GuestReminderRepository reminders;
    private final GuestDeviceRepository devices;
    private final MediaRepository mediaRepository;
    private final WebPushService webPushService;
    private final GuestPushRateLimiter rateLimiter;

    public GuestPushController(GuestDeviceService deviceService, GuestReminderRepository reminders,
                               GuestDeviceRepository devices, MediaRepository mediaRepository,
                               WebPushService webPushService, GuestPushRateLimiter rateLimiter) {
        this.deviceService = deviceService;
        this.reminders = reminders;
        this.devices = devices;
        this.mediaRepository = mediaRepository;
        this.webPushService = webPushService;
        this.rateLimiter = rateLimiter;
    }

    /** Registers or refreshes this browser. Returns {key} only when a new key was issued. */
    @PostMapping("/device")
    public ResponseEntity<?> device(@RequestHeader(value = KEY_HEADER, required = false) String key,
                                    @RequestBody PushSubscriptionController.SubscriptionRequest request,
                                    HttpServletRequest http) {
        if (!webPushService.isEnabled()) {
            return ResponseEntity.status(503).body(Map.of("error", "Browser push is not configured"));
        }
        // The real client address: Caddy's X-Forwarded-For is applied (server.forward-headers-strategy)
        if (!rateLimiter.allow("device:" + http.getRemoteAddr(), DEVICE_LIMIT_PER_HOUR, Duration.ofHours(1))) {
            return tooMany();
        }
        String p256dh = request.keys() == null ? null : request.keys().p256dh();
        String auth = request.keys() == null ? null : request.keys().auth();
        String error = webPushService.subscriptionError(request.endpoint(), p256dh, auth);
        if (error != null) {
            return ResponseEntity.badRequest().body(Map.of("error", error));
        }
        Instant expiration = request.expirationTime() == null ? null : Instant.ofEpochMilli(request.expirationTime());
        GuestDeviceService.Registration registration =
                deviceService.register(key, request.endpoint(), p256dh, auth, expiration);
        return ResponseEntity.ok(registration.newKey() == null ? Map.of() : Map.of("key", registration.newKey()));
    }

    @GetMapping("/reminders")
    public ResponseEntity<List<GuestReminderDto>> list(@RequestHeader(value = KEY_HEADER, required = false) String key) {
        Optional<GuestDeviceEntity> device = deviceService.authenticate(key);
        if (device.isEmpty()) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(reminders.findByDevice_IdOrderByCreatedAtDesc(device.get().getId()).stream()
                .map(GuestReminderDto::of).toList());
    }

    @PutMapping("/reminders/{mediaId}")
    public ResponseEntity<?> save(@RequestHeader(value = KEY_HEADER, required = false) String key,
                                  @PathVariable Long mediaId, @RequestBody GuestReminderRequest request) {
        Optional<GuestDeviceEntity> device = deviceService.authenticate(key);
        if (device.isEmpty()) {
            return ResponseEntity.status(401).build();
        }
        int lead = request.leadMinutes() == null ? 0 : request.leadMinutes();
        if (lead < 0 || lead > ReminderEntity.MAX_LEAD_MINUTES) {
            return ResponseEntity.badRequest().body(Map.of("error", "Lead time must be between 0 and "
                    + ReminderEntity.MAX_LEAD_MINUTES + " minutes"));
        }
        String releaseType = request.releaseType() == null ? null : request.releaseType().trim().toUpperCase(Locale.ROOT);
        if (releaseType != null && !ReminderEntity.RELEASE_TYPES.contains(releaseType)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Release type must be JAPAN, SUB or DUB"));
        }
        if (mediaRepository.findById(mediaId).isEmpty()) {
            return ResponseEntity.status(404).body(Map.of("error", "Show not found"));
        }
        Long deviceId = device.get().getId();
        Optional<GuestReminderEntity> existing = reminders.findByDevice_IdAndMediaId(deviceId, mediaId);
        if (existing.isEmpty() && reminders.countByDevice_Id(deviceId) >= GuestReminderEntity.MAX_PER_DEVICE) {
            return ResponseEntity.status(409).body(Map.of("error", "Reminder limit reached"));
        }
        GuestReminderEntity reminder = existing.orElseGet(() -> {
            GuestReminderEntity created = new GuestReminderEntity();
            created.setDevice(device.get());
            created.setMediaId(mediaId);
            return created;
        });
        reminder.setLeadMinutes(lead);
        if (releaseType != null) {
            reminder.setReleaseType(releaseType);
        }
        try {
            reminder = reminders.save(reminder);
        } catch (DataIntegrityViolationException e) {
            // Two saves raced; the other one won and holds the same preference
            reminder = reminders.findByDevice_IdAndMediaId(deviceId, mediaId).orElseThrow();
        }
        return ResponseEntity.ok(GuestReminderDto.of(reminder));
    }

    @DeleteMapping("/reminders/{mediaId}")
    public ResponseEntity<Void> delete(@RequestHeader(value = KEY_HEADER, required = false) String key,
                                       @PathVariable Long mediaId) {
        Optional<GuestDeviceEntity> device = deviceService.authenticate(key);
        if (device.isEmpty()) {
            return ResponseEntity.status(401).build();
        }
        reminders.deleteByDeviceAndMedia(device.get().getId(), mediaId);
        return ResponseEntity.noContent().build();
    }

    /** Sends a test notification to this browser. */
    @PostMapping("/test")
    public ResponseEntity<?> test(@RequestHeader(value = KEY_HEADER, required = false) String key) {
        Optional<GuestDeviceEntity> device = deviceService.authenticate(key);
        if (device.isEmpty()) {
            return ResponseEntity.status(401).build();
        }
        if (!webPushService.isEnabled()) {
            return ResponseEntity.status(503).body(Map.of("error", "Browser push is not configured"));
        }
        GuestDeviceEntity d = device.get();
        if (!rateLimiter.allow("test:" + d.getId(), TEST_LIMIT_PER_HOUR, Duration.ofHours(1))) {
            return tooMany();
        }
        WebPushService.Result result = webPushService.sendTo(d.getEndpoint(), d.getP256dh(), d.getAuth(),
                new PushMessage("Test notification", "Episode reminders will look like this.", "/", null, "test"),
                Duration.ofMinutes(10));
        if (result == WebPushService.Result.SENT) {
            d.setLastSuccessAt(Instant.now());
            devices.save(d);
        } else if (result == WebPushService.Result.GONE || result == WebPushService.Result.REJECTED) {
            devices.delete(d);
        }
        return ResponseEntity.ok(Map.of("sent", result == WebPushService.Result.SENT ? 1 : 0));
    }

    private static ResponseEntity<Map<String, String>> tooMany() {
        return ResponseEntity.status(429).body(Map.of("error", "Too many requests. Try again later."));
    }
}
