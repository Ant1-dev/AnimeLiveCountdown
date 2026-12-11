# Show page: "Remind me" with a no-account calendar, and follow tracking

Date: 2026-12-11
Status: draft, awaiting approval

## Why

Google Analytics, Nov 13 – Dec 10:
- 477 visitors, 78% of them from Google search.
- Most land on one show's page, stay about 16 seconds, and never come back (538 visits from 477
  people).
- Follows and sign-ups are flat, at 2 accounts and 2 follows.

Searchers come for "when does episode N air", get the answer and leave. Reminders exist, but only
for signed-in users, and signing in is the step searchers skip. Analytics also records no follow
events, so guest follows (in-browser since Dec 7) are invisible.

## Goals

- A **"Remind me when Ep N airs"** button beside the countdown on every airing show's page.
- **Signed-out visitors** get a real reminder with no account: subscribing their calendar to that
  show. The calendar keeps updating every week. "Sign in for phone notifications" is the second
  option.
- **Signed-in users** get the existing reminder dialog (push and Discord).
- **The countdown moves up** so a searcher sees it and the button without scrolling.
- **Follows and reminder actions show up in Google Analytics** as events, for signed-in and
  signed-out visitors alike.

## Non-goals

- Push notifications without an account.
- Changing the per-user calendar feed, or adding reminders on the schedule cards. Only the
  analytics events are added there.
- Sub and dub times in the show calendar. It uses the same broadcast time as the countdown.

## Approaches

The open choice was what "Remind me" does for someone who isn't signed in:
- **A.** Ask them to sign in (what the site does today). No new backend work, but it's the step
  people skip.
- **B (chosen by the user).** "Add to my calendar" with no account: a public calendar feed per
  show, with sign-in offered underneath.
- **Not considered further:** browser push without an account. It needs anonymous push
  subscriptions, which is far more backend work.

## Design

### Backend: a public calendar per show

- **Endpoint:** `GET /api/calendar/anime/{mediaId}.ics`. It's public, and returns 404 for an
  unknown show.
- **Contents:** the show's next episode, from `media` (`next_airing_at` /
  `next_airing_episode`), kept in the feed for 6 hours after it starts, the same as the per-user
  feed. With nothing upcoming, the calendar is valid but empty, so subscriptions don't break
  between seasons or on breaks.
- **Reuse:** it's built with the existing `IcsCalendarWriter`. The writer gets an optional
  calendar name and an optional at-airing alert (`VALARM`, `TRIGGER:PT0M`). This feed uses both,
  and the per-user feed stays as it is.
- **Calendar name:** `{Title} · Anime Live Countdown`.
- **Response:**
  - `Cache-Control: public, max-age=900` (unlike the per-user feed, it holds nothing private)
  - `X-Robots-Tag: noindex`
  - the same `text/calendar` type as the per-user feed
  - `REFRESH-INTERVAL` of 1 hour, as today
- **What calendars do with it:**
  - Apple Calendar and Outlook show the alert.
  - Google Calendar ignores alerts in subscribed calendars, and uses the user's default for that
    calendar if they set one.
  - Google refreshes subscribed calendars on its own schedule, up to about a day. That's fine for
    weekly shows.
  - The copy doesn't promise an alert on every calendar app.

### Frontend: the button and its menu

- **Where:** directly under the countdown, as `Remind me when Ep {N} airs`. It shows only when
  the page has an upcoming episode.
- **Hard to miss.** The user asked that it be obvious this feature exists, or nobody will use it.
  - **The button is the page's main action:** a large filled button in the site accent colour,
    with a bell icon, the full width of the countdown box. It's at least 48px tall, the largest
    button on the page, and the only filled accent button near the countdown, so nothing competes
    with it.
  - **A helper line sits under it:** `Get an alert for every new episode. No account needed.` For
    signed-in users it reads: `Get a notification when each new episode airs.`
  - **It's visible straight away.** On a phone (375px wide) the countdown and the button are both
    in the first screen, with no scrolling. This gets checked in the browser.
  - **Once a visitor has subscribed or set a reminder,** the button changes to a quieter
    `Reminder set ✓` state, outlined rather than filled. For calendar subscribers this state is
    remembered in the browser, per show. Clicking it opens the same menu again.
- **Signed in:** opens the existing reminder dialog (`ReminderDialogService`).
- **Signed out:** opens a small menu with:
  1. **Google Calendar.** Opens
     `https://calendar.google.com/calendar/render?cid=webcal://api.animelivecountdown.com/api/calendar/anime/{id}.ics`
     in a new tab.
  2. **Apple or Outlook calendar.** Opens `webcal://api.animelivecountdown.com/api/calendar/anime/{id}.ics`.
  3. **Sign in for phone notifications.** Opens the existing sign-in dialog.

  The feed URL is built from `environment.apiUrl`, so local dev points at the local backend.
- **Subscribing doesn't follow the show.** Follow stays its own button. *(My call. Following
  quietly on subscribe would surprise people.)*

### Moving the countdown up

The countdown box moves from the bottom of the page to directly under the title and Follow button.
It replaces the small "Next episode: N · date" line there, which says the same thing. Everything
below it keeps its order. The final placement gets checked in the browser at desktop and phone
widths before shipping.

### Google Analytics events

- **Helper:** a small `AnalyticsService.track(name, params)` that calls the `gtag` already loaded
  in `index.html`. It does nothing during server rendering or when `gtag` is missing, for example
  when blocked.
- **Events:**
  - `follow` / `unfollow`: `{ media_id, signed_in, source: 'show_page' | 'schedule_card' }`
  - `reminder_open`: `{ media_id, signed_in }`. Sent when "Remind me" is clicked.
  - `calendar_subscribe`: `{ media_id, calendar: 'google' | 'apple_outlook' }`
  - `sign_in_prompt`: `{ source: 'reminder_menu' | 'follow_snackbar' }`. Sent when a sign-in
    prompt's button is clicked.
- **No personal data:** the events carry show IDs and flags only.
- **Your part:** in GA Admin → Key events, mark `follow` and `calendar_subscribe` as key events,
  so they show on the home cards. Until you do, they still appear under Reports → Engagement →
  Events.

## Testing

- **Backend:**
  - Writer tests for the calendar name and the alert, and that the per-user output is unchanged.
  - Service tests: an upcoming episode is included, an aired one is dropped after 6 hours, and an
    unknown show gives empty.
  - Controller tests: 200 with the `text/calendar` type, and 404.
- **Frontend:**
  - `AnalyticsService` is a no-op without `gtag`, and calls it with the right arguments.
  - The reminder button: signed-in opens the dialog, signed-out shows the three options with the
    right links.
  - Follow events fire from both places.
- **In the browser:** check the new layout at desktop and phone widths, and open the feed URL
  against the local backend.

## Left to the builder

- Exact styling of the button and menu. Use the existing Material menu and the site's button
  styles.
- The CSS for the moved countdown.
