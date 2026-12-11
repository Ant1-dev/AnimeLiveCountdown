package com.Toine.animeCountdownBackend.services.notifications;

import com.Toine.animeCountdownBackend.repositories.GuestDeviceRepository;
import com.Toine.animeCountdownBackend.repositories.GuestPushSentRepository;
import com.Toine.animeCountdownBackend.repositories.NotificationRepository;
import com.Toine.animeCountdownBackend.repositories.PushSubscriptionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * Scheduled entry points for episode reminders. Kept apart from ScheduleService (the AniList sync)
 * and never calls AniList: it only reads the schedule the sync has already stored.
 */
@Component
public class EpisodeReminderJob {
    private static final Logger logger = LoggerFactory.getLogger(EpisodeReminderJob.class);
    /** A guest device with no push, visit or registration for this long is dropped. */
    private static final Duration GUEST_INACTIVE = Duration.ofDays(180);

    private final ReminderDispatchService dispatchService;
    private final GuestReminderDispatchService guestDispatchService;
    private final GuestPushSentRepository guestPushSentRepository;
    private final GuestDeviceRepository guestDeviceRepository;
    private final DelayAlertService delayAlertService;
    private final PushSubscriptionRepository subscriptionRepository;
    private final NotificationRepository notificationRepository;
    private final boolean enabled;
    private final Duration retention;

    public EpisodeReminderJob(ReminderDispatchService dispatchService,
                              GuestReminderDispatchService guestDispatchService,
                              GuestPushSentRepository guestPushSentRepository,
                              GuestDeviceRepository guestDeviceRepository,
                              DelayAlertService delayAlertService,
                              PushSubscriptionRepository subscriptionRepository,
                              NotificationRepository notificationRepository,
                              @Value("${app.notifications.enabled:true}") boolean enabled,
                              @Value("${app.notifications.retention:P90D}") Duration retention) {
        this.dispatchService = dispatchService;
        this.guestDispatchService = guestDispatchService;
        this.guestPushSentRepository = guestPushSentRepository;
        this.guestDeviceRepository = guestDeviceRepository;
        this.delayAlertService = delayAlertService;
        this.subscriptionRepository = subscriptionRepository;
        this.notificationRepository = notificationRepository;
        this.enabled = enabled;
        this.retention = retention;
    }

    @Scheduled(fixedDelayString = "${app.notifications.dispatch.interval:PT30S}",
               initialDelayString = "${app.notifications.dispatch.initial-delay:PT20S}")
    public void sendDueReminders() {
        if (!enabled) {
            return;
        }
        try {
            dispatchService.dispatchDue(Instant.now());
        } catch (RuntimeException e) {
            logger.error("Episode reminder run failed", e);
        }
    }

    /**
     * Reminders for devices without an account, on their own schedule (the scheduler has several
     * threads), so a slow guest run never delays signed-in reminders.
     */
    @Scheduled(fixedDelayString = "${app.notifications.dispatch.interval:PT30S}",
               initialDelayString = "${app.notifications.guest.initial-delay:PT25S}")
    public void sendDueGuestReminders() {
        if (!enabled) {
            return;
        }
        try {
            guestDispatchService.dispatchDue(Instant.now());
        } catch (RuntimeException e) {
            logger.error("Guest episode reminder run failed", e);
        }
    }

    /** Tells followers about delays and breaks the AniList and AnimeSchedule syncs flagged. */
    @Scheduled(fixedDelayString = "${app.notifications.delay-alerts.interval:PT1M}",
               initialDelayString = "${app.notifications.delay-alerts.initial-delay:PT1M}")
    public void sendDelayAlerts() {
        if (!enabled) {
            return;
        }
        try {
            delayAlertService.alertPending(Instant.now());
        } catch (RuntimeException e) {
            logger.error("Delay alert run failed", e);
        }
    }

    /** Daily: drops push subscriptions past their expiration time and old bell entries. */
    @Scheduled(cron = "${app.notifications.cleanup.cron:0 17 4 * * *}")
    public void cleanUp() {
        Instant now = Instant.now();
        int subscriptions = subscriptionRepository.deleteExpired(now);
        int notifications = notificationRepository.deleteOlderThan(now.minus(retention));
        int guestDevices = guestDeviceRepository.deleteExpired(now)
                + guestDeviceRepository.deleteInactive(now.minus(GUEST_INACTIVE));
        int guestSent = guestPushSentRepository.deleteOlderThan(now.minus(retention));
        if (guestDevices > 0 || guestSent > 0) {
            logger.info("Removed {} expired guest device(s) and {} old guest push record(s)", guestDevices, guestSent);
        }
        if (subscriptions > 0 || notifications > 0) {
            logger.info("Removed {} expired push subscription(s) and {} old notification(s)", subscriptions, notifications);
        }
    }
}
