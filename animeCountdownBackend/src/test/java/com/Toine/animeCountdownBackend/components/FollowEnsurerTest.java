package com.Toine.animeCountdownBackend.components;

import com.Toine.animeCountdownBackend.models.postgreEntities.MediaEntity;
import com.Toine.animeCountdownBackend.models.postgreEntities.UserEntity;
import com.Toine.animeCountdownBackend.repositories.FavoriteMediaRepository;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class FollowEnsurerTest {

    @Test
    void insertsWithoutFailingOnAnExistingOrConcurrentFollow() {
        FavoriteMediaRepository repo = mock(FavoriteMediaRepository.class);
        UserEntity user = new UserEntity();
        user.setId(42L);
        MediaEntity media = new MediaEntity();
        media.setId(10L);

        new FollowEnsurer(repo).ensure(user, media);

        // A conflict-safe insert: a catch can't rescue a unique violation inside an outer transaction
        verify(repo).insertIfAbsent(eq(42L), eq(10L), any());
        verify(repo, never()).save(any());
    }
}
