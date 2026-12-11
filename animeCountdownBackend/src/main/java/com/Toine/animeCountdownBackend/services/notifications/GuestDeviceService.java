package com.Toine.animeCountdownBackend.services.notifications;

import com.Toine.animeCountdownBackend.components.FollowEnsurer;
import com.Toine.animeCountdownBackend.models.postgreEntities.GuestDeviceEntity;
import com.Toine.animeCountdownBackend.models.postgreEntities.GuestReminderEntity;
import com.Toine.animeCountdownBackend.models.postgreEntities.MediaEntity;
import com.Toine.animeCountdownBackend.models.postgreEntities.PushSubscriptionEntity;
import com.Toine.animeCountdownBackend.models.postgreEntities.ReminderEntity;
import com.Toine.animeCountdownBackend.models.postgreEntities.UserEntity;
import com.Toine.animeCountdownBackend.repositories.GuestDeviceRepository;
import com.Toine.animeCountdownBackend.repositories.GuestReminderRepository;
import com.Toine.animeCountdownBackend.repositories.MediaRepository;
import com.Toine.animeCountdownBackend.repositories.PushSubscriptionRepository;
import com.Toine.animeCountdownBackend.repositories.ReminderRepository;
import com.Toine.animeCountdownBackend.repositories.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Browsers that get push reminders without an account. A browser proves who it is with a random
 * device key it keeps in localStorage; only the key's SHA-256 is stored here.
 *
 * A push endpoint lives in exactly one of push_subscription (signed in) and guest_device, so one
 * browser is never pushed twice for the same episode.
 */
@Service
public class GuestDeviceService {
    private static final SecureRandom RANDOM = new SecureRandom();

    private final GuestDeviceRepository devices;
    private final PushSubscriptionRepository subscriptions;
    private final GuestReminderRepository guestReminders;
    private final ReminderRepository userReminders;
    private final MediaRepository mediaRepository;
    private final UserRepository userRepository;
    private final FollowEnsurer followEnsurer;

    public GuestDeviceService(GuestDeviceRepository devices, PushSubscriptionRepository subscriptions,
                              GuestReminderRepository guestReminders, ReminderRepository userReminders,
                              MediaRepository mediaRepository, UserRepository userRepository,
                              FollowEnsurer followEnsurer) {
        this.devices = devices;
        this.subscriptions = subscriptions;
        this.guestReminders = guestReminders;
        this.userReminders = userReminders;
        this.mediaRepository = mediaRepository;
        this.userRepository = userRepository;
        this.followEnsurer = followEnsurer;
    }

    /** The device that was registered, and its new key when one was issued (null otherwise). */
    public record Registration(GuestDeviceEntity device, String newKey) {
    }

    /**
     * Registers or refreshes a browser's push subscription. A valid key keeps its device (and its
     * reminders), even if the endpoint changed. Without one, a known endpoint gets a new key for its
     * existing device: only that browser knows its endpoint and keys.
     */
    @Transactional
    public Registration register(String presentedKey, String endpoint, String p256dh, String auth, Instant expiration) {
        Optional<GuestDeviceEntity> byKey = findByKey(presentedKey);
        GuestDeviceEntity device;
        String newKey = null;
        if (byKey.isPresent()) {
            device = byKey.get();
            if (!endpoint.equals(device.getEndpoint())) {
                Optional<GuestDeviceEntity> holder = devices.findByEndpoint(endpoint);
                if (holder.isPresent() && !holder.get().getId().equals(device.getId())) {
                    devices.delete(holder.get());
                    devices.flush(); // Free the endpoint before this device takes it
                }
            }
        } else {
            device = devices.findByEndpoint(endpoint).orElseGet(GuestDeviceEntity::new);
            newKey = newKey();
            device.setTokenHash(hash(newKey));
        }
        device.setEndpoint(endpoint);
        device.setP256dh(p256dh);
        device.setAuth(auth);
        device.setExpirationTime(expiration);
        device.setLastSeenAt(Instant.now());
        subscriptions.deleteByEndpoint(endpoint);
        return new Registration(devices.save(device), newKey);
    }

    /** The device a key belongs to, marked as seen now. Empty for a missing or unknown key. */
    @Transactional
    public Optional<GuestDeviceEntity> authenticate(String key) {
        Optional<GuestDeviceEntity> device = findByKey(key);
        device.ifPresent(d -> d.setLastSeenAt(Instant.now()));
        return device;
    }

    /**
     * Moves a device's reminders and push subscription into a user's account and deletes the device.
     * A reminder the user already has for a show wins; shows no longer stored are skipped. Each moved
     * show is followed, since signed-in reminders only fire for followed shows. Returns how many
     * reminders moved; an unknown key changes nothing and returns 0, so repeating a claim is safe.
     */
    @Transactional
    public int claim(Long userId, String key) {
        return findByKey(key).map(d -> claimDevice(userId, d.getId())).orElse(0);
    }

    /**
     * The same merge for a browser identified by its push endpoint: a signed-in subscribe of an
     * endpoint a guest device holds. Holding the endpoint is the proof register already trusts.
     */
    @Transactional
    public int claimByEndpoint(Long userId, String endpoint) {
        if (endpoint == null) {
            return 0;
        }
        return devices.findByEndpoint(endpoint).map(d -> claimDevice(userId, d.getId())).orElse(0);
    }

    private int claimDevice(Long userId, Long deviceId) {
        // Sign-in can claim one device twice at once (claim-device and subscribe): run them in turn
        Optional<GuestDeviceEntity> found = devices.lockById(deviceId);
        if (found.isEmpty()) {
            return 0; // The other claim already moved it
        }
        GuestDeviceEntity device = found.get();
        UserEntity user = userRepository.getReferenceById(userId);
        int moved = 0;
        for (GuestReminderEntity guest : guestReminders.findByDevice_IdOrderByCreatedAtDesc(device.getId())) {
            Optional<MediaEntity> media = mediaRepository.findById(guest.getMediaId());
            if (media.isEmpty() || userReminders.findByUser_IdAndMediaId(userId, guest.getMediaId()).isPresent()) {
                continue;
            }
            ReminderEntity reminder = new ReminderEntity();
            reminder.setUser(user);
            reminder.setMediaId(guest.getMediaId());
            reminder.setLeadMinutes(guest.getLeadMinutes());
            reminder.setReleaseType(guest.getReleaseType());
            reminder.setPushEnabled(true);
            reminder.setDiscordEnabled(false);
            userReminders.save(reminder);
            followEnsurer.ensure(user, media.get());
            moved++;
        }

        PushSubscriptionEntity subscription = subscriptions.findByEndpoint(device.getEndpoint())
                .orElseGet(PushSubscriptionEntity::new);
        subscription.setUser(user);
        subscription.setEndpoint(device.getEndpoint());
        subscription.setP256dh(device.getP256dh());
        subscription.setAuth(device.getAuth());
        subscription.setExpirationTime(device.getExpirationTime());
        devices.delete(device);
        subscriptions.save(subscription);
        return moved;
    }

    private Optional<GuestDeviceEntity> findByKey(String key) {
        if (key == null || key.isBlank() || key.length() > 128) {
            return Optional.empty();
        }
        return devices.findByTokenHash(hash(key));
    }

    static String newKey() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Lowercase hex SHA-256 of a device key. */
    public static String hash(String key) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
