package com.Toine.animeCountdownBackend.services.notifications;

import com.Toine.animeCountdownBackend.models.postgreEntities.MediaEntity;
import com.Toine.animeCountdownBackend.repositories.FavoriteMediaRepository;
import com.Toine.animeCountdownBackend.repositories.MediaInfoRepository;
import com.Toine.animeCountdownBackend.repositories.MediaRepository;
import com.Toine.animeCountdownBackend.repositories.NotificationSettingsRepository;
import com.Toine.animeCountdownBackend.repositories.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The public per-show calendar: the show's next episode, with an alert at airing time. */
class CalendarFeedServiceShowTest {

    private static final Instant NOW = Instant.parse("2026-12-11T12:00:00Z");

    private final MediaRepository mediaRepository = mock(MediaRepository.class);
    private final MediaInfoRepository mediaInfoRepository = mock(MediaInfoRepository.class);
    private CalendarFeedService service;

    @BeforeEach
    void setUp() {
        when(mediaInfoRepository.findAllById(any())).thenReturn(List.of());
        service = new CalendarFeedService(mock(NotificationSettingsRepository.class), mock(FavoriteMediaRepository.class),
                mediaInfoRepository, mock(UserRepository.class), mediaRepository, "https://animelivecountdown.com");
    }

    private void show(Instant airingAt, Integer episode) {
        MediaEntity m = new MediaEntity();
        m.setId(7L);
        m.setTitle_English("Frieren");
        m.setNext_Airing_At(airingAt);
        m.setNext_Airing_Episode(episode);
        when(mediaRepository.findById(7L)).thenReturn(Optional.of(m));
    }

    @Test
    void upcomingEpisodeIncluded() {
        show(NOW.plus(Duration.ofDays(2)), 10);
        String ics = service.feedForShow(7L, NOW);
        assertTrue(ics.contains("SUMMARY:Frieren - Episode 10"));
        assertTrue(ics.contains("X-WR-CALNAME:Frieren · Anime Live Countdown"));
        assertTrue(ics.contains("X-WR-CALDESC:New episodes of Frieren"));
        assertFalse(ics.contains("shows you follow"));
        assertTrue(ics.contains("BEGIN:VALARM"));
    }

    @Test
    void airedMoreThanSixHoursAgoDropped() {
        show(NOW.minus(Duration.ofHours(7)), 10);
        assertFalse(service.feedForShow(7L, NOW).contains("BEGIN:VEVENT"));
    }

    @Test
    void knownShowWithNothingUpcomingIsEmptyCalendar() {
        show(null, null);
        String ics = service.feedForShow(7L, NOW);
        assertTrue(ics.contains("BEGIN:VCALENDAR"));
        assertFalse(ics.contains("BEGIN:VEVENT"));
    }

    @Test
    void removedShowStillGetsAValidEmptyCalendar() {
        // Finished shows nobody signed in follows are pruned from media; calendars subscribed to
        // them must keep refreshing instead of erroring
        when(mediaRepository.findById(8L)).thenReturn(Optional.empty());
        String ics = service.feedForShow(8L, NOW);
        assertTrue(ics.contains("BEGIN:VCALENDAR"));
        assertTrue(ics.contains("X-WR-CALNAME:Anime Live Countdown"));
        assertFalse(ics.contains("BEGIN:VEVENT"));
    }
}
