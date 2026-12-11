package com.Toine.animeCountdownBackend.services.notifications;

import com.Toine.animeCountdownBackend.models.postgreEntities.NotificationEntity;
import com.Toine.animeCountdownBackend.services.releases.ReleaseTimes;
import com.Toine.animeCountdownBackend.utils.Slugs;

import java.time.Duration;
import java.time.Instant;

/**
 * The browser push for one due episode reminder: the same title, text, link, tag and lifetime for
 * signed-in reminders and for reminders on devices without an account.
 */
public record EpisodePush(PushMessage message, Duration ttl, String kind) {

    /** Shortest time a push service keeps a message for an offline device. */
    private static final Duration MIN_TTL = Duration.ofMinutes(5);

    public static EpisodePush of(ReminderCandidate c, Instant now) {
        ReleaseTimes.Stream stream = stream(c);
        String title = c.displayTitle();
        String message = DueEpisodeSelector.describe(c.episode(), c.airingAt(), now,
                DueEpisodeSelector.versionLabel(c.releaseType()), stream == null ? null : stream.label());
        String kind = NotificationEntity.episodeKind(c.releaseType());
        // Keep it queued for an offline device until an hour after airing, then let it drop
        Duration ttl = Duration.between(now, c.airingAt().plus(Duration.ofHours(1)));
        if (ttl.compareTo(MIN_TTL) < 0) {
            ttl = MIN_TTL;
        }
        String tag = "m" + c.mediaId() + "e" + c.episode() + switch (kind) {
            case NotificationEntity.KIND_EPISODE_SUB -> "s";
            case NotificationEntity.KIND_EPISODE_DUB -> "d";
            default -> "";
        };
        String path = Slugs.animePath(c.mediaId(), title);
        return new EpisodePush(new PushMessage(title, message, path, c.coverImageUrl(), tag), ttl, kind);
    }

    /** The release's main streaming link, or null (JAPAN reminders have none). */
    public static ReleaseTimes.Stream stream(ReminderCandidate c) {
        return ReleaseTimes.primaryStream(c.streamsJson()).orElse(null);
    }
}
