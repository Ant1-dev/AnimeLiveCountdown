# Guest Following Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Signed-out visitors can follow shows and track episodes in their browser; signing in moves it all into their account.

**Architecture:** Guest follows live in localStorage. A public backend endpoint turns them into the same `FollowView`s signed-in users get, so episode math stays in `FollowingService.java`. `FollowingService` (Angular) keeps its API and switches between a guest store and the existing HTTP store; on sign-in it calls an import endpoint, then clears the guest list.

**Tech Stack:** Spring Boot 3 / Java 25 / JUnit 5 + Mockito; Angular (signals, standalone components), Karma/Jasmine.

**Spec:** `docs/superpowers/specs/2026-12-07-guest-following-design.md`

## Global Constraints

- Max 200 guest follows per request and in storage.
- localStorage key: `alc.guestFollows`. Every storage access in try/catch; never touched during SSR.
- Guest endpoints: `POST /api/following/guest`, `POST /api/following/guest/airing/{weekDay}?tz=`; import: `POST /api/auth/following/import`. All `Cache-Control: no-store`.
- Body shape for all three: `{ "follows": [{ "mediaId": number, "watchedEpisode": number, "addedDate"?: ISO string }] }`.
- Copy: first guest follow → "Following! Sign in to get notified when new episodes air". Following page nudge → "Sign in to get notified and keep your shows on every device".
- Notifications, reminders, reactions, calendar, AniList stay sign-in only.

## Review Focus

- A signed-in visitor on a fresh page load must not see guest follows flash before their account loads (wait for `whenSessionChecked`).
- Guest list naming a show that no longer exists → silently dropped from views, not an error.
- Import when the account already follows a show with higher progress → account progress kept.
- Import fails (network) → guest list kept and retried next load; never cleared before success.
- Guest progress beyond latest aired (stale local value) → clamped in the view, not rejected.

---

### Task 1: Backend guest views and import

**Files:**
- Create: `animeCountdownBackend/src/main/java/com/Toine/animeCountdownBackend/dto/GuestFollowsRequest.java`
- Create: `animeCountdownBackend/src/main/java/com/Toine/animeCountdownBackend/controllers/GuestFollowingController.java`
- Modify: `animeCountdownBackend/src/main/java/com/Toine/animeCountdownBackend/services/FollowingService.java`
- Modify: `animeCountdownBackend/src/main/java/com/Toine/animeCountdownBackend/controllers/FollowingController.java`
- Test: `animeCountdownBackend/src/test/java/com/Toine/animeCountdownBackend/services/FollowingServiceTest.java`

**Interfaces:**
- Produces: `record GuestFollowsRequest(@NotNull @Size(max=200) List<@Valid Entry> follows)` with `record Entry(@NotNull @Positive Long mediaId, @NotNull @PositiveOrZero Integer watchedEpisode, Instant addedDate)`.
- Produces: `List<FollowView> FollowingService.guestViews(List<GuestFollowsRequest.Entry>)`, `List<FollowView> guestAiringOn(List<Entry>, DayOfWeek, ZoneId)`, `List<FollowView> importFollows(long userId, List<Entry>)`.

- [ ] Tests: `guestViewsDropUnknownShowsAndClampProgress` (unknown id absent; watched 9 on a show with latest aired 6 → watchedEpisode 6, behind 0), `guestAiringOnUsesTheSameWindows` (mirror of the existing My Schedule test), `importCreatesMissingFollowsWithGuestAddedDate`, `importKeepsTheHigherProgress` (account 5 / guest 3 → 5; account 2 / guest 4 → 4), `importIgnoresUnknownShows`.
- [ ] Run `./mvnw test -Dtest=FollowingServiceTest` → new tests fail.
- [ ] Implement: shared private `views(List<FavoriteMediaEntity>, Instant)` path; guest methods build transient `FavoriteMediaEntity`s from `mediaRepository.findAllById` (never saved). Import uses `favoriteRepository.findFollows(userId, ids)` for existing rows, `saveAll` for new ones, AniList `followed`/`progressed` hooks as today. Controllers: guest controller at `/api/following/guest` (public via existing `/api/**` permitAll); `@PostMapping("/import")` on `FollowingController`.
- [ ] Run `./mvnw test` → all pass.

### Task 2: Frontend guest store + sign-in merge

**Files:**
- Create: `animeCountdownApp/src/app/services/guest-follows.store.ts`
- Modify: `animeCountdownApp/src/app/services/following.service.ts`
- Test: `animeCountdownApp/src/app/services/guest-follows.store.spec.ts`

**Interfaces:**
- Produces: `GuestFollowsStore` (`providedIn: 'root'`): `entries(): GuestFollowEntry[]`, `add(mediaId)`, `remove(mediaId)`, `setProgress(mediaId, watched)`, `clear()`; `GuestFollowEntry = { mediaId: number; watchedEpisode: number; addedDate: string; progressUpdatedAt: string | null }`.
- Produces on `FollowingService`: `readonly isGuest: Signal<boolean>`, unchanged `follow/unfollow/setProgress/markNextWatched/airingOn/follows/continueWatching/loaded/get/isFollowing`.

- [ ] Spec: store add/remove/setProgress persist across a new instance; cap at 200; storage throwing → in-memory still works.
- [ ] Implement store; in `FollowingService` wait for `auth.whenSessionChecked()` before first load; signed out → `POST /following/guest` with store entries; signed in with non-empty store → import, then `store.clear()`, then load; import error → keep store.
- [ ] `npx ng test --watch=false` and `npx ng build` pass.

### Task 3: Open the follow UI to guests

**Files:**
- Modify: `media-info/follow-controls/follow-controls.component.html` (drop `@if (user())`)
- Modify: `home/weekly-schedule/shows/show/show.component.ts` (no sign-in block; first guest follow copy)
- Modify: `app.routes.ts` (drop `authGuard` on `/following`)
- Modify: `following/following.component.html|ts` (AniList panel only when signed in; guest nudge)
- Modify: `home/home-feed/home-feed.component.ts|html` (toggle for guests with ≥1 follow)
- Modify: `header/header.component.html` (My Schedule/Following links for guests with follows)

- [ ] Implement; `npx ng build` passes.
- [ ] Manual in browser: guest follows a show from a card and a show page → appears in Following and My shows; mark episode watched; reload keeps it.
