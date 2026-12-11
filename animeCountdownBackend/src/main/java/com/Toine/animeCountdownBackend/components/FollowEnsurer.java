package com.Toine.animeCountdownBackend.components;

import com.Toine.animeCountdownBackend.models.postgreEntities.FavoriteMediaEntity;
import com.Toine.animeCountdownBackend.models.postgreEntities.MediaEntity;
import com.Toine.animeCountdownBackend.models.postgreEntities.UserEntity;
import com.Toine.animeCountdownBackend.repositories.FavoriteMediaRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import java.time.Instant;

/** Adds a show to a user's follows if it isn't there. Signed-in reminders only fire for followed shows. */
@Component
public class FollowEnsurer {
    private final FavoriteMediaRepository favoriteMediaRepository;

    public FollowEnsurer(FavoriteMediaRepository favoriteMediaRepository) {
        this.favoriteMediaRepository = favoriteMediaRepository;
    }

    public void ensure(UserEntity user, MediaEntity media) {
        if (favoriteMediaRepository.existsByUserIdAndMediaId(user.getId(), media.getId())) {
            return;
        }
        FavoriteMediaEntity favorite = new FavoriteMediaEntity();
        favorite.setUser(user);
        favorite.setMedia(media);
        favorite.setAddedDate(Instant.now());
        try {
            favoriteMediaRepository.save(favorite);
        } catch (DataIntegrityViolationException ignored) {
            // Already followed (concurrent request)
        }
    }
}
