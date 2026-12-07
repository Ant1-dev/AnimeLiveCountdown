package com.Toine.animeCountdownBackend.controllers;

import com.Toine.animeCountdownBackend.dto.FollowView;
import com.Toine.animeCountdownBackend.dto.GuestFollowsRequest;
import com.Toine.animeCountdownBackend.services.AiringDayWindows;
import com.Toine.animeCountdownBackend.services.FollowingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.DayOfWeek;
import java.util.List;

/**
 * Following for signed-out visitors. Their follows live in their browser; these endpoints only turn
 * that list into views (progress, episodes behind, My Schedule). Nothing is stored. POST so long
 * lists fit and show IDs stay out of URLs.
 */
@RestController
@RequestMapping("/api/following/guest")
@Validated
public class GuestFollowingController {
    private final FollowingService service;

    public GuestFollowingController(FollowingService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<List<FollowView>> views(@RequestBody @Valid GuestFollowsRequest request) {
        return noStore(service.guestViews(request.follows()));
    }

    /** My Schedule: the guest's shows airing on this weekday in the viewer's timezone. */
    @PostMapping("/airing/{weekDay}")
    public ResponseEntity<List<FollowView>> airingOn(
            @PathVariable
            @Pattern(regexp = "^(MONDAY|TUESDAY|WEDNESDAY|THURSDAY|FRIDAY|SATURDAY|SUNDAY)$",
                     message = "Invalid day of week")
            String weekDay,
            @RequestParam(name = "tz", required = false) @Size(max = 64) String timeZone,
            @RequestBody @Valid GuestFollowsRequest request) {
        return noStore(service.guestAiringOn(request.follows(), DayOfWeek.valueOf(weekDay),
                AiringDayWindows.resolveZone(timeZone)));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
