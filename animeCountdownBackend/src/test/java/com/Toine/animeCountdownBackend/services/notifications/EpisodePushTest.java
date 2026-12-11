package com.Toine.animeCountdownBackend.services.notifications;

import com.Toine.animeCountdownBackend.models.postgreEntities.NotificationEntity;
import com.Toine.animeCountdownBackend.models.postgreEntities.ReminderEntity;
import com.Toine.animeCountdownBackend.utils.Slugs;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EpisodePushTest {

    private static final Instant NOW = Instant.parse("2026-11-20T14:45:00Z");

    @Test
    void japanTagAndTtl() {
        ReminderCandidate c = new ReminderCandidate(1L, 10L, 15, true, false, NOW.plus(Duration.ofMinutes(15)), 5,
                "Frieren", "Sousou no Frieren", "https://img/1.png");

        EpisodePush push = EpisodePush.of(c, NOW);

        assertEquals("m10e5", push.message().tag());
        assertEquals(Duration.ofMinutes(75), push.ttl());
        assertEquals(NotificationEntity.KIND_EPISODE, push.kind());
        assertEquals(Slugs.animePath(10, "Frieren"), push.message().url());
        assertEquals("Frieren", push.message().title());
    }

    @Test
    void subTagSuffixAndMinimumTtl() {
        Instant aired = NOW.minus(Duration.ofMinutes(58));
        ReminderCandidate c = new ReminderCandidate(1L, 10L, 0, true, false, aired, null, 5,
                "Frieren", "Sousou no Frieren", null, ReminderEntity.TYPE_SUB, null);

        EpisodePush push = EpisodePush.of(c, NOW);

        assertEquals("m10e5s", push.message().tag());
        assertEquals(Duration.ofMinutes(5), push.ttl());
        assertEquals(NotificationEntity.KIND_EPISODE_SUB, push.kind());
    }
}
