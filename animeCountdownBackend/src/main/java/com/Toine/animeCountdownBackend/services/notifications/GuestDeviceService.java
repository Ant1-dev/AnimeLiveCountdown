package com.Toine.animeCountdownBackend.services.notifications;

import com.Toine.animeCountdownBackend.models.postgreEntities.GuestDeviceEntity;
import com.Toine.animeCountdownBackend.repositories.GuestDeviceRepository;
import com.Toine.animeCountdownBackend.repositories.PushSubscriptionRepository;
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

    public GuestDeviceService(GuestDeviceRepository devices, PushSubscriptionRepository subscriptions) {
        this.devices = devices;
        this.subscriptions = subscriptions;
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
