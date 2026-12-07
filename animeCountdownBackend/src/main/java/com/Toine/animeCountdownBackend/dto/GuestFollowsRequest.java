package com.Toine.animeCountdownBackend.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

/**
 * Follows kept in a signed-out visitor's browser: sent to get their views, and once more on sign-in
 * to move them into the account.
 */
public record GuestFollowsRequest(@NotNull @Size(max = MAX_FOLLOWS) List<@NotNull @Valid Entry> follows) {
    public static final int MAX_FOLLOWS = 200;

    /** @param addedDate when the guest followed the show; null if the browser didn't send one */
    public record Entry(@NotNull @Positive Long mediaId,
                        @NotNull @PositiveOrZero Integer watchedEpisode,
                        Instant addedDate) {
    }
}
