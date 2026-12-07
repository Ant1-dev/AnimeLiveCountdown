package com.Toine.animeCountdownBackend.services;

import com.Toine.animeCountdownBackend.dto.FollowView;
import com.Toine.animeCountdownBackend.dto.GuestFollowsRequest;
import com.Toine.animeCountdownBackend.models.postgreEntities.FavoriteMediaEntity;
import com.Toine.animeCountdownBackend.models.postgreEntities.MediaEntity;
import com.Toine.animeCountdownBackend.models.postgreEntities.MediaInfoEntity;
import com.Toine.animeCountdownBackend.repositories.FavoriteMediaRepository;
import com.Toine.animeCountdownBackend.repositories.MediaInfoRepository;
import com.Toine.animeCountdownBackend.repositories.MediaRepository;
import com.Toine.animeCountdownBackend.repositories.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.*;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

class FollowingServiceTest {
    private static final Instant NOW = Instant.parse("2026-11-11T12:00:00Z"); // a Wednesday
    private static final long ME = 1L;

    private FavoriteMediaRepository favorites;
    private MediaRepository media;
    private MediaInfoRepository mediaInfo;
    private FollowingService service;

    @BeforeEach
    void setUp() {
        favorites = mock(FavoriteMediaRepository.class);
        media = mock(MediaRepository.class);
        mediaInfo = mock(MediaInfoRepository.class);
        service = new FollowingService(favorites, media, mediaInfo,
                mock(UserRepository.class), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void listReportsProgressAndHowFarBehind() {
        FavoriteMediaEntity airing = follow(10L, "RELEASING", 7, NOW.plusSeconds(3600), 2);
        FavoriteMediaEntity finished = follow(11L, "FINISHED", null, null, 10);
        when(favorites.findFollowsWithMedia(ME)).thenReturn(List.of(airing, finished));
        MediaInfoEntity info = new MediaInfoEntity();
        info.setId(11L);
        info.setTotalepisodes(12);
        when(mediaInfo.findAllById(List.of(11L))).thenReturn(List.of(info));

        List<FollowView> views = service.list(ME);

        assertEquals(6, views.get(0).latestAiredEpisode());
        assertEquals(4, views.get(0).behind());
        assertEquals(12, views.get(1).latestAiredEpisode());
        assertEquals(2, views.get(1).behind());
    }

    @Test
    void progressCanOnlyBeSetOnYourOwnFollow() {
        // The show exists and someone else follows it, but this user doesn't: the lookup is by user
        when(favorites.findFollow(ME, 10L)).thenReturn(Optional.empty());

        ResponseStatusException e = assertThrows(ResponseStatusException.class, () -> service.setProgress(ME, 10L, 3));

        assertEquals(HttpStatus.NOT_FOUND, e.getStatusCode());
        verify(favorites, never()).save(any());
    }

    @Test
    void progressIsSavedWithinAiredEpisodes() {
        FavoriteMediaEntity f = follow(10L, "RELEASING", 7, NOW.plusSeconds(3600), 2);
        when(favorites.findFollow(ME, 10L)).thenReturn(Optional.of(f));

        FollowView view = service.setProgress(ME, 10L, 6);

        assertEquals(6, f.getWatchedEpisode());
        assertEquals(NOW, f.getProgressUpdatedAt());
        assertEquals(0, view.behind());
        verify(favorites).save(f);
    }

    @Test
    void progressBeyondTheLatestAiredEpisodeOrNegativeIsRejected() {
        FavoriteMediaEntity f = follow(10L, "RELEASING", 7, NOW.plusSeconds(3600), 2);
        when(favorites.findFollow(ME, 10L)).thenReturn(Optional.of(f));

        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ResponseStatusException.class, () -> service.setProgress(ME, 10L, 7)).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ResponseStatusException.class, () -> service.setProgress(ME, 10L, -1)).getStatusCode());
        assertEquals(2, f.getWatchedEpisode());
    }

    @Test
    void unfollowingAShowYouDontFollowIs404() {
        when(favorites.removeFavoriteMedia(ME, 10L)).thenReturn(0);

        assertThrows(ResponseStatusException.class, () -> service.unfollow(ME, 10L));
    }

    @Test
    void mySchedulePicksFollowedShowsAiringThatDayInTheViewersTimezone() {
        // Thursday 02:00 UTC = Wednesday 21:00 in New York
        FavoriteMediaEntity lateWednesdayNy = follow(20L, "RELEASING", 3, Instant.parse("2026-11-12T02:00:00Z"), 0);
        FavoriteMediaEntity thursday = follow(21L, "RELEASING", 5, Instant.parse("2026-11-12T18:00:00Z"), 0);
        FavoriteMediaEntity finished = follow(22L, "FINISHED", null, null, 0);
        when(favorites.findFollowsWithMedia(ME)).thenReturn(List.of(thursday, lateWednesdayNy, finished));

        List<Long> wednesdayNy = ids(service.airingOn(ME, DayOfWeek.WEDNESDAY, ZoneId.of("America/New_York")));
        List<Long> thursdayUtc = ids(service.airingOn(ME, DayOfWeek.THURSDAY, ZoneOffset.UTC));

        assertEquals(List.of(20L), wednesdayNy);
        assertEquals(List.of(20L, 21L), thursdayUtc);
    }

    // Guest follows: views built from the browser's list, never saved

    @Test
    void guestViewsDropUnknownShowsAndClampProgress() {
        MediaEntity airing = follow(10L, "RELEASING", 7, NOW.plusSeconds(3600), 0).getMedia();
        when(media.findAllById(List.of(10L, 99L))).thenReturn(List.of(airing));

        List<FollowView> views = service.guestViews(List.of(entry(10L, 9, null), entry(99L, 1, null)));

        assertEquals(List.of(10L), ids(views));
        assertEquals(6, views.get(0).watchedEpisode()); // only 6 have aired
        assertEquals(0, views.get(0).behind());
        verifyNoInteractions(favorites);
    }

    @Test
    void guestViewsKeepTheGuestsAddedDate() {
        Instant added = Instant.parse("2026-11-01T00:00:00Z");
        MediaEntity airing = follow(10L, "RELEASING", 7, NOW.plusSeconds(3600), 0).getMedia();
        when(media.findAllById(List.of(10L))).thenReturn(List.of(airing));

        assertEquals(added, service.guestViews(List.of(entry(10L, 2, added))).get(0).addedDate());
    }

    @Test
    void guestScheduleUsesTheSameDayWindowsAsMySchedule() {
        MediaEntity lateWednesdayNy = follow(20L, "RELEASING", 3, Instant.parse("2026-11-12T02:00:00Z"), 0).getMedia();
        MediaEntity thursday = follow(21L, "RELEASING", 5, Instant.parse("2026-11-12T18:00:00Z"), 0).getMedia();
        when(media.findAllById(List.of(21L, 20L))).thenReturn(List.of(thursday, lateWednesdayNy));
        List<GuestFollowsRequest.Entry> guest = List.of(entry(21L, 0, null), entry(20L, 0, null));

        assertEquals(List.of(20L), ids(service.guestAiringOn(guest, DayOfWeek.WEDNESDAY, ZoneId.of("America/New_York"))));
        assertEquals(List.of(20L, 21L), ids(service.guestAiringOn(guest, DayOfWeek.THURSDAY, ZoneOffset.UTC)));
    }

    // Import: guest follows move into the account on sign-in

    @Test
    void importCreatesMissingFollowsWithTheGuestsAddedDateAndProgress() {
        Instant added = Instant.parse("2026-11-01T00:00:00Z");
        MediaEntity airing = follow(10L, "RELEASING", 7, NOW.plusSeconds(3600), 0).getMedia();
        when(media.findAllById(List.of(10L))).thenReturn(List.of(airing));
        when(favorites.findFollows(ME, List.of(10L))).thenReturn(List.of());

        service.importFollows(ME, List.of(entry(10L, 4, added)));

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<FavoriteMediaEntity>> saved = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(favorites).saveAll(saved.capture());
        FavoriteMediaEntity created = saved.getValue().get(0);
        assertEquals(10L, created.getMedia().getId());
        assertEquals(4, created.getWatchedEpisode());
        assertEquals(added, created.getAddedDate());
    }

    @Test
    void importKeepsTheHigherProgress() {
        FavoriteMediaEntity aheadInAccount = follow(10L, "RELEASING", 7, NOW.plusSeconds(3600), 5);
        FavoriteMediaEntity aheadAsGuest = follow(11L, "RELEASING", 7, NOW.plusSeconds(3600), 2);
        when(media.findAllById(List.of(10L, 11L))).thenReturn(List.of(aheadInAccount.getMedia(), aheadAsGuest.getMedia()));
        when(favorites.findFollows(ME, List.of(10L, 11L))).thenReturn(List.of(aheadInAccount, aheadAsGuest));

        service.importFollows(ME, List.of(entry(10L, 3, null), entry(11L, 4, null)));

        assertEquals(5, aheadInAccount.getWatchedEpisode());
        assertEquals(4, aheadAsGuest.getWatchedEpisode());
        assertEquals(NOW, aheadAsGuest.getProgressUpdatedAt());
    }

    @Test
    void importIgnoresUnknownShows() {
        when(media.findAllById(List.of(99L))).thenReturn(List.of());
        when(favorites.findFollows(ME, List.of())).thenReturn(List.of());

        service.importFollows(ME, List.of(entry(99L, 1, null)));

        verify(favorites, never()).saveAll(argThat(list -> list.iterator().hasNext()));
    }

    private static GuestFollowsRequest.Entry entry(long mediaId, int watched, Instant added) {
        return new GuestFollowsRequest.Entry(mediaId, watched, added);
    }

    private static List<Long> ids(List<FollowView> views) {
        return views.stream().map(v -> v.media().getId()).toList();
    }

    private static FavoriteMediaEntity follow(long mediaId, String status, Integer nextEp, Instant nextAt, int watched) {
        MediaEntity m = new MediaEntity();
        m.setId(mediaId);
        m.setStatus(status);
        m.setNext_Airing_Episode(nextEp);
        m.setNext_Airing_At(nextAt);
        FavoriteMediaEntity f = new FavoriteMediaEntity();
        f.setMedia(m);
        f.setWatchedEpisode(watched);
        return f;
    }
}
