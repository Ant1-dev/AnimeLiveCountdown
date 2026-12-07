# Guest following

## Why
Since the Nov 15 relaunch: ~490 visitors, 2 sign-ups, 12s average engagement (peer median ~35s).
Following a show requires an account: signed-out visitors don't see the Follow button on a show page,
and the card's Follow says "Sign in to follow shows". Most leave instead. Guest following lets anyone
follow shows and track episodes immediately; signing in becomes the way to get notifications and sync.

## Goals
- Signed-out visitors can follow/unfollow shows, track watched episodes, use Following and "My shows".
- When they sign in, their guest follows and progress move into their account with nothing lost.

## Non-goals
- Notifications, reminders, Discord, calendar feed, reactions and AniList for guests (still sign-in only).
- Syncing guest data across devices.

## Anti-goals
- Guests see a broken or empty state anywhere a signed-in user wouldn't.
- Any guest data reaching the database before sign-in, or throwaway user rows.
- Signing in losing or lowering anyone's progress.

## Approaches considered
- **A. Browser storage + backend views (chosen).** Follows saved in localStorage; a public endpoint turns
  the list into the same `Follow` objects signed-in users get. Reuses the backend's episode logic.
- B. Browser only: store media snapshots and copy the "behind" math to the frontend. Stale airing times,
  logic in two places.
- C. Hidden guest accounts with a device token. Notifications without sign-up, but junk user rows and a
  new credential to secure.

## Design

### Storage (browser)
- localStorage key `alc.guestFollows`: `[{ mediaId, watchedEpisode, addedDate, progressUpdatedAt }]`.
- At most 200 follows. All reads/writes wrapped in try/catch; storage unavailable → guest following
  works for the visit only.
- Never touched during server rendering.

### Backend (public, no account)
- `POST /api/following/guest` body `{ follows: [{ mediaId, watchedEpisode }] }` → `Follow[]` built by the
  same code as `GET /api/auth/following` (latest aired, behind). Unknown IDs are dropped; watched episode
  is clamped to 0..latest aired. Max 200 entries; `Cache-Control: no-store`.
- `POST /api/following/guest/airing/{weekDay}?tz=` same body → My Schedule for that day, same windows
  as the signed-in endpoint.
- POST (not GET) so long lists don't hit URL limits and IDs don't end up in access logs as query strings.

### Backend (merge on sign-in)
- `POST /api/auth/following/import` same body → for each show: create the follow if missing (using the
  guest's added date); if it exists, keep the higher watched episode (capped at latest aired).
  Returns the full `Follow[]`. Idempotent, so a retry after a dropped response is safe.

### Frontend
- `FollowingService` keeps its current API (`follow`, `unfollow`, `setProgress`, `airingOn`, `follows`,
  `continueWatching`). Signed out, it reads/writes the guest list and asks the public endpoint for views;
  signed in, it works exactly as today.
- On sign-in: if the guest list isn't empty, call import, then clear the guest list, then load. If import
  fails, keep the guest list and try again on the next sign-in/page load.
- Show page: Follow button and episode +/− visible to everyone.
- Cards: Follow works for guests. First guest follow shows "Following! Sign in to get notified when new
  episodes air".
- `/following`: no longer requires sign-in. AniList panel hidden for guests; a short sign-in nudge
  ("Sign in to get notified and keep your shows on every device") shown instead.
- Home: the "My shows / All shows" toggle appears for guests once they follow at least one show.
  Default stays All shows.

### Testing
- Backend: unit tests for the guest view endpoint (unknown IDs, clamping, size limit) and import
  (new follow, existing follow keeps higher progress, idempotent retry).
- Frontend: FollowingService guest mode (add/remove/progress persist; storage unavailable) and the
  sign-in merge (success clears the list; failure keeps it).
- Manual: follow as guest → sign in → shows and progress present; guest list cleared.

## Left to the builder
- Exact copy for the nudges; component-level styling of the sign-in nudge.
- Whether the guest view is refreshed on a timer like the signed-in one (follow the existing polling).
