package com.Toine.animeCountdownBackend.controllers;

import com.Toine.animeCountdownBackend.services.notifications.CalendarFeedService;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CalendarFeedControllerTest {

    private final CalendarFeedService service = mock(CalendarFeedService.class);
    private final CalendarFeedController controller = new CalendarFeedController(service);

    @Test
    void showFeedIsPublicCacheableCalendar() {
        when(service.feedForShow(eq(7L), any())).thenReturn(Optional.of("BEGIN:VCALENDAR"));
        ResponseEntity<String> response = controller.showFeed(7L);
        assertEquals(200, response.getStatusCode().value());
        assertEquals("text/calendar;charset=UTF-8", response.getHeaders().getContentType().toString());
        assertEquals("max-age=900, public", response.getHeaders().getCacheControl());
        assertEquals("noindex", response.getHeaders().getFirst("X-Robots-Tag"));
    }

    @Test
    void unknownShowIs404() {
        when(service.feedForShow(eq(8L), any())).thenReturn(Optional.empty());
        assertEquals(404, controller.showFeed(8L).getStatusCode().value());
    }
}
