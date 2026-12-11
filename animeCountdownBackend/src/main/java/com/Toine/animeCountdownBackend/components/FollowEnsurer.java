package com.Toine.animeCountdownBackend.components;

import com.Toine.animeCountdownBackend.models.postgreEntities.MediaEntity;
import com.Toine.animeCountdownBackend.models.postgreEntities.UserEntity;
import com.Toine.animeCountdownBackend.repositories.FavoriteMediaRepository;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * Adds a show to a user's follows if it isn't there. Signed-in reminders only fire for followed
 * shows. Safe inside a transaction that races with another insert of the same follow.
 */
@Component
public class FollowEnsurer {
    private final FavoriteMediaRepository favoriteMediaRepository;

    public FollowEnsurer(FavoriteMediaRepository favoriteMediaRepository) {
        this.favoriteMediaRepository = favoriteMediaRepository;
    }

    public void ensure(UserEntity user, MediaEntity media) {
        favoriteMediaRepository.insertIfAbsent(user.getId(), media.getId(), Instant.now());
    }
}
