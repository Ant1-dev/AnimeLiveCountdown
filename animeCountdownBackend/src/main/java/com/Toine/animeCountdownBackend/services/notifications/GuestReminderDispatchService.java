package com.Toine.animeCountdownBackend.services.notifications;

import com.Toine.animeCountdownBackend.models.postgreEntities.GuestDeviceEntity;
import com.Toine.animeCountdownBackend.models.postgreEntities.ReminderEntity;
import com.Toine.animeCountdownBackend.repositories.GuestDeviceRepository;
import com.Toine.animeCountdownBackend.repositories.GuestPushSentRepository;
import com.Toine.animeCountdownBackend.repositories.GuestReminderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Sends due reminders to devices without an account, with the same timing and push content as
 * signed-in reminders. Each (device, show, episode, kind) is recorded in guest_push_sent before the
 * push goes out, so a push is never repeated.
 */
@Service
public class GuestReminderDispatchService {
    private static final Logger logger = LoggerFactory.getLogger(GuestReminderDispatchService.class);

    private final GuestReminderRepository reminderRepository;
    private final GuestPushSentRepository sentRepository;
    private final GuestDeviceRepository deviceRepository;
    private final WebPushService webPushService;
    private final DueEpisodeSelector selector;
    private final int maxPerRun;

    public GuestReminderDispatchService(GuestReminderRepository reminderRepository,
                                        GuestPushSentRepository sentRepository,
                                        GuestDeviceRepository deviceRepository,
                                        WebPushService webPushService,
                                        @Value("${app.notifications.dispatch.interval:PT30S}") Duration interval,
                                        @Value("${app.notifications.dispatch.grace:PT15M}") Duration grace,
                                        @Value("${app.notifications.guest.max-per-run:500}") int maxPerRun) {
        this.reminderRepository = reminderRepository;
        this.sentRepository = sentRepository;
        this.deviceRepository = deviceRepository;
        this.webPushService = webPushService;
        this.selector = new DueEpisodeSelector(interval, grace);
        this.maxPerRun = maxPerRun;
    }

    /** Sends every guest reminder due at {@code now}. Returns how many new pushes were recorded. */
    public int dispatchDue(Instant now) {
        if (!webPushService.isEnabled()) {
            return 0;
        }
        Instant from = selector.windowStart(now);
        Instant to = selector.windowEnd(now, ReminderEntity.MAX_LEAD_MINUTES);
        // userId holds the device id in these candidates
        List<ReminderCandidate> candidates = new ArrayList<>(reminderRepository.findCandidates(from, to));
        candidates.addAll(reminderRepository.findReleaseCandidates(from, to));
        int created = 0;
        for (ReminderCandidate candidate : candidates) {
            if (created >= maxPerRun) {
                // The rest stay due through the grace window and go out on the next runs
                logger.warn("Guest reminder run hit its cap of {}; continuing next run", maxPerRun);
                break;
            }
            if (!selector.isDue(candidate, now)) {
                continue;
            }
            try {
                if (deliver(candidate, now)) {
                    created++;
                }
            } catch (RuntimeException e) {
                logger.error("{} guest reminder for device {} media {} episode {} failed", candidate.releaseType(),
                        candidate.userId(), candidate.mediaId(), candidate.episode(), e);
            }
        }
        if (created > 0) {
            logger.info("Sent {} guest episode reminder(s)", created);
        }
        return created;
    }

    private boolean deliver(ReminderCandidate c, Instant now) {
        EpisodePush push = EpisodePush.of(c, now);
        if (sentRepository.insertIfAbsent(c.userId(), c.mediaId(), c.episode(), push.kind(), now) == 0) {
            return false; // Already sent this episode in this version
        }
        Optional<GuestDeviceEntity> found = deviceRepository.findById(c.userId());
        if (found.isEmpty()) {
            return true;
        }
        GuestDeviceEntity device = found.get();
        WebPushService.Result result = webPushService.sendTo(device.getEndpoint(), device.getP256dh(),
                device.getAuth(), push.message(), push.ttl());
        if (result == WebPushService.Result.SENT) {
            device.setLastSuccessAt(now);
            deviceRepository.save(device);
        } else if (result == WebPushService.Result.GONE || result == WebPushService.Result.REJECTED) {
            logger.info("Guest device {} is {}; removing it and its reminders", device.getId(), result);
            deviceRepository.delete(device);
        }
        return true;
    }
}
