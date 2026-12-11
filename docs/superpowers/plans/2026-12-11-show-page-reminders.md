# Show Page Reminders Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a big "Remind me when Ep N airs" button under a moved-up countdown on show pages. It
offers a no-account calendar subscription for signed-out visitors and the existing reminder
dialog for signed-in users. Follows and reminder actions are tracked in Google Analytics.

**Architecture:**
- A public per-show ICS feed, built by the existing `IcsCalendarWriter`.
- A small `AnalyticsService` wrapping the global `gtag`.
- A new `RemindMeComponent` on the show page, using a Material menu.

**Tech Stack:** Spring Boot / Java 25 with JUnit 5 + Mockito, and Angular 20 with signals,
Angular Material and Karma/Jasmine.

**Spec:** `docs/superpowers/specs/2026-12-11-show-page-reminders-design.md`

## Global Constraints

- Feed path `GET /api/calendar/anime/{mediaId}.ics`.
  - Headers: `text/calendar; charset=UTF-8`, `Cache-Control: public, max-age=900`,
    `X-Robots-Tag: noindex`.
  - Unknown show → 404.
  - Episodes are kept for 6 hours after they start.
  - Calendar name `{Title} · Anime Live Countdown`.
  - Alert `VALARM` with `TRIGGER:PT0M`, on this feed only.
- The per-user feed's output must not change.
- Google link:
  `https://calendar.google.com/calendar/render?cid=` + `webcal://{apiHost}/api/calendar/anime/{id}.ics`.
- Apple/Outlook link: `webcal://{apiHost}/api/calendar/anime/{id}.ics`.
- `apiHost` comes from `environment.apiUrl`, with the scheme and the trailing `/api/` removed.
- Copy:
  - Button: `Remind me when Ep {N} airs`
  - Set state: `Reminder set ✓`
  - Helper for guests: `Get an alert for every new episode. No account needed.`
  - Helper when signed in: `Get a notification when each new episode airs.`
  - Menu items: `Google Calendar`, `Apple or Outlook calendar`, `Sign in for phone notifications`
- Events:
  - `follow` / `unfollow`: `{media_id, signed_in, source}`, where `source` is `show_page` or
    `schedule_card`
  - `reminder_open`: `{media_id, signed_in}`
  - `calendar_subscribe`: `{media_id, calendar}`, where `calendar` is `google` or `apple_outlook`
  - `sign_in_prompt`: `{source}`, where `source` is `reminder_menu` or `follow_snackbar`
- The button is a filled accent-colour button, full width, at least 48px tall, with a bell icon.
  On a 375px-wide viewport the countdown and button are visible without scrolling.
- Guest "set" state is stored in localStorage key `alc.calendarSubs` (an array of media IDs), and
  only in the browser.
- Commits have no attribution lines.

## Review Focus

1. **A show with no upcoming episode** (finished, or on a break with no date). No button, and no
   broken layout. Test: Task 3 `hidesWithoutUpcomingEpisode`.
2. **Ad blockers remove `gtag`.** Every click still works. Test: Task 2 `noGtagIsNoOp`.
3. **Server-side rendering.** No `window` or `localStorage` access on the server. Test: Task 3
   `rendersOnServerWithoutStorage`.
4. **A subscribed calendar between seasons.** The feed stays valid with zero events, not a 404.
   Test: Task 1 `knownShowWithNothingUpcomingIsEmptyCalendar`.
5. **Titles with commas, semicolons or newlines** in the calendar name. They're escaped. Test:
   Task 1 `calendarNameIsEscaped`.

---

### Task 1: Per-show calendar feed

**Files:**
- Modify: `animeCountdownBackend/src/main/java/com/Toine/animeCountdownBackend/services/notifications/IcsCalendarWriter.java`
- Modify: `.../services/notifications/CalendarFeedService.java`
- Modify: `.../controllers/CalendarFeedController.java`
- Test: `.../services/notifications/IcsCalendarWriterTest.java` (exists) and
  `CalendarFeedServiceShowTest.java` (new)

**Interfaces:**
- Produces:
  - `IcsCalendarWriter.write(List<Episode> episodes, Instant now, String calendarName, boolean alarmAtStart)`.
    The existing `write(episodes, now)` delegates with `("Anime Live Countdown", false)`, so its
    output is byte-identical to today's.
  - `CalendarFeedService.feedForShow(long mediaId, Instant now) -> Optional<String>`. It's empty
    when the media row doesn't exist. It uses `mediaRepository.findById` and the
    `mediaInfoRepository` duration, which defaults to 24.
  - The controller gains `@GetMapping("/api/calendar/anime/{mediaId}.ics")`.

- [ ] **Step 1: Write the failing tests.**
  - Writer:
    - `showCalendarHasNameAndAlarm`: the output contains
      `X-WR-CALNAME:Frieren · Anime Live Countdown`, `BEGIN:VALARM`, `TRIGGER:PT0M`,
      `ACTION:DISPLAY` and `END:VALARM`.
    - `calendarNameIsEscaped`: the name `A, B; C` gives `X-WR-CALNAME:A\, B\; C · Anime Live Countdown`.
    - `perUserOutputUnchanged`: the existing tests still pass, and `write(eps, now)` has no
      `VALARM`.
  - Service (mocked repositories):
    - `upcomingEpisodeIncluded`
    - `airedMoreThanSixHoursAgoDropped`
    - `knownShowWithNothingUpcomingIsEmptyCalendar`: the output contains `BEGIN:VCALENDAR` and no
      `BEGIN:VEVENT`.
    - `unknownShowIsEmpty`: `Optional.empty()`.
  - Controller: either a `@WebMvcTest`, or a direct call checking status, content type and
    headers. 200 for a known show, 404 for an unknown one.
- [ ] **Step 2:** Run
  `./mvnw -q test -Dtest='IcsCalendarWriterTest,CalendarFeedServiceShowTest'` from
  `animeCountdownBackend/`, with env vars loaded. Expected: FAIL.
- [ ] **Step 3:** Implement the change. `VALARM` sits inside each `VEVENT` with
  `DESCRIPTION:{title} - Episode {n}`.
- [ ] **Step 4:** Run the same command. Expected: PASS.
- [ ] **Step 5: Commit**: `git commit -m "Add a public calendar feed per show"`

### Task 2: Analytics helper and follow events

**Files:**
- Create: `animeCountdownApp/src/app/services/analytics.service.ts` and `.spec.ts`
- Modify: `animeCountdownApp/src/app/media-info/follow-controls/follow-controls.component.ts`,
  for `source: 'show_page'`
- Modify: `animeCountdownApp/src/app/home/weekly-schedule/shows/show/show.component.ts`, for
  `source: 'schedule_card'` and `sign_in_prompt` (`follow_snackbar`) on the snackbar action

**Interfaces:**
- Produces: `@Injectable({providedIn:'root'}) class AnalyticsService` with
  `track(name: string, params?: Record<string, string | number | boolean>): void`. It calls
  `(window as any).gtag('event', name, params)` only in the browser and only when `gtag` is a
  function. Any thrown error is swallowed.
- Events fire on success, inside `next`. `signed_in` = `!following.isGuest()` as it was before
  the request.

- [ ] **Step 1: Write the failing specs.**
  - `callsGtagWithEvent`: spy on `window.gtag`. `track('follow',{media_id:1})` calls it with
    `('event','follow',{media_id:1})`.
  - `noGtagIsNoOp`: delete `window.gtag`, and the call doesn't throw.
- [ ] **Step 2:** Run `npx ng test --watch=false --browsers=ChromeHeadless`. Expected: FAIL.
- [ ] **Step 3:** Implement the service and add the `track` calls.
- [ ] **Step 4:** Run the same command. Expected: PASS.
- [ ] **Step 5: Commit**: `git commit -m "Track follows in Google Analytics"`

### Task 3: Remind me button and the moved countdown

**Files:**
- Create: `animeCountdownApp/src/app/media-info/remind-me/remind-me.component.ts`, `.html`,
  `.css` and `.spec.ts`
- Create: `animeCountdownApp/src/app/services/calendar-subs.store.ts`
- Modify: `animeCountdownApp/src/app/services/notifications/reminder-dialog.service.ts`. `open`
  returns `Observable<unknown>`: the dialog's `afterClosed()`, or `EMPTY` when it opened sign-in
  instead.
- Modify: `animeCountdownApp/src/app/media-info/media-info.component.html`, `.ts` and `.css`
- Modify: `animeCountdownApp/src/app/shared-components/icon/icon.component.ts`. Add a `'bell'`
  icon, using Lucide's bell paths.

**Interfaces:**
- Produces:
  - `CalendarSubsStore` (root). `has(id): boolean` is a signal-backed read, and `add(id): void`.
    It reads and writes localStorage key `alc.calendarSubs` in the browser only, wrapped in
    try/catch, the same pattern as `GuestFollowsStore`.
  - `RemindMeComponent`, selector `app-remind-me`.
    - Inputs: `mediaId: number`, `title: string`, `episode: number | null | undefined`.
    - Renders nothing when `episode` is null or undefined.
    - **Signed in:** loads `ReminderService.get(mediaId)`. `isSet` = a reminder exists. A click
      opens `ReminderDialogService.open({mediaId, title, nextEpisode: episode})` and reloads the
      reminder when the dialog closes.
    - **Guest:** `isSet` = `CalendarSubsStore.has(mediaId)`. A click opens a `mat-menu` with the
      three items. Each calendar item opens its link (Google in `_blank`, webcal through
      `window.location.href`), calls `store.add(id)`, and tracks `calendar_subscribe`. Sign-in
      opens `SignInComponent` and tracks `sign_in_prompt` (`reminder_menu`).
    - Every click tracks `reminder_open`.
- **Layout:** in `media-info.component.html`:
  - Move the whole countdown block into `.media-info`, directly after
    `<app-follow-controls>` and the schedule note.
  - Delete the `.airing-info` "Next episode" block.
  - Put `<app-remind-me>` inside the countdown box, under the timer, passing `mediaDetails().id`,
    `displayTitle()` and `mediaDetails().nextepisode` when `timeRemaining()` is set.
  - Adjust `.countdown-container` CSS so it fits the column, with no full-page width.

- [ ] **Step 1: Write the failing specs** for `RemindMeComponent`, using fake `AuthService`,
  `ReminderService`, `ReminderDialogService` and `AnalyticsService`:
  - `hidesWithoutUpcomingEpisode`: `episode = null` → no button.
  - `guestSeesCalendarOptions`: click → the menu shows three items. The Google item's link equals
    `https://calendar.google.com/calendar/render?cid=webcal://localhost:8080/api/calendar/anime/5.ics`
    (dev `apiUrl`).
  - `guestSubscribeMarksSet`: after the Apple item, the button text is `Reminder set ✓` and
    `track` was called with `calendar_subscribe` and `{media_id:5, calendar:'apple_outlook'}`.
  - `signedInOpensReminderDialog`: click → `open` was called with `{mediaId:5, title:'T', nextEpisode:10}`.
  - `rendersOnServerWithoutStorage`: with the `PLATFORM_ID` `'server'` provider, it creates and
    renders the button with no localStorage access (spy).
  - `buttonText`: `Remind me when Ep 10 airs`, plus the guest helper line.
- [ ] **Step 2:** Run `npx ng test --watch=false --browsers=ChromeHeadless`. Expected: FAIL.
- [ ] **Step 3:** Implement the store, the component, the icon, the dialog-service return value
  and the layout move.
- [ ] **Step 4:** Run the same command. Expected: PASS. Then run `npx ng build`. Expected: the
  build succeeds.
- [ ] **Step 5: Commit**: `git commit -m "Add Remind me with calendar subscribe under a moved-up countdown"`

### Task 4: Check in the browser and open the PR

- [ ] **Step 1:** Start the local backend (Bash, in the background, with env vars) and the
  frontend (`preview_start` `frontend`). Open a releasing show's page.
- [ ] **Step 2:** At 375×812 and on desktop:
  - The countdown and the button are visible without scrolling.
  - The button is the most prominent control.
  - The menu works.
  - `curl -i localhost:8080/api/calendar/anime/{id}.ics` returns 200 `text/calendar` with one
    `VEVENT` and a `VALARM`.
- [ ] **Step 3:** Run the full backend suite, `./mvnw -q test`, and the frontend tests. Expected:
  all pass.
- [ ] **Step 4:** Push the branch and open a non-draft PR to `main`, with no attribution lines.
