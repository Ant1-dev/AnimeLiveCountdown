# Phone reminders without an account

Date: 2026-12-11
Status: draft, awaiting approval

## Why

The site is moving to ad revenue and tips, so no feature should sit behind sign-in. Phone (push)
reminders are the main remaining wall: the show page's Remind me menu says "Sign in for phone
notifications". Every push subscription and reminder is currently tied to an account.

## Goals

- **One-tap reminders, no account.** A signed-out visitor taps **Phone notifications**, picks
  when to be reminded (the same choices signed-in users get), allows notifications, and gets a
  push for each new episode.
- **Merge on sign-in.** If they sign in later, their reminders and their phone move into the
  account, the same way guest follows do. No duplicates, no lost reminders.
- **Honest numbers.** No hidden accounts. `app_user` keeps counting real sign-ups only.

## Non-goals

- The notification bell and Discord alerts for visitors without an account. They come later on
  the same device model.
- A page listing all reminders for visitors without an account. They manage each reminder from
  the show page.

## Approaches

- **A (chosen by the user): device-only reminders.** The browser's push subscription plus a
  secret device key is the identity. New tables hold devices and their reminders, and sign-in and
  account code are untouched.
- **B: hidden guest accounts.** Reuses everything, but fills `app_user` with anonymous rows, and
  every "is this person signed in?" check would have to tell guests apart.

## Design

### Data

New tables, created by Hibernate. RLS is enabled with no policies through `SchemaMigrations`, like
every other table.

- **`guest_device`**
  - `id`
  - `token_hash`: the SHA-256 of the device key, unique, 64 characters
  - `endpoint`: unique, at most 2048 characters
  - `p256dh`, `auth`, `expiration_time`
  - `created_at`, `last_seen_at`, `last_success_at`
- **`guest_reminder`**
  - `id`
  - `device_id`: references `guest_device`, deleted with the device
  - `media_id`, `lead_minutes`, `release_type` (`JAPAN` / `SUB` / `DUB`), `created_at`
  - unique on `(device_id, media_id)`
  - **at most 200 per device**, the same cap as guest follows
- **`guest_push_sent`**
  - `device_id`, `media_id`, `episode`, `kind`, `sent_at`
  - unique on `(device_id, media_id, episode, kind)`
  - This is the dedupe key. Insert first with `ON CONFLICT DO NOTHING` and send only when the
    insert created the row, exactly like signed-in reminders.
  - Rows older than 90 days are removed by the existing daily cleanup.

### The device key

- **Issuing:** registering a device returns a random 32-byte key (base64url) **once**. The server
  stores only its SHA-256 hash.
- **Storing:** the browser keeps the key in localStorage under `alc.deviceKey` and sends it as
  `X-Device-Key` on every device call.
- **Lost key:** if the browser loses the key but registers the same push endpoint again, the
  server issues a new key for that existing device. Only that browser knows its endpoint and keys,
  so this is safe, and it keeps the browser's reminders.
- **Unknown key:** an unknown or missing key gets 401 on the reminder endpoints.

### API

All public endpoints, under `/api/guest/push`:

| Method and path | What it does |
|---|---|
| `POST /device` | Registers or refreshes this browser's push subscription. Validated exactly like the signed-in subscribe: allowed push hosts only, and valid keys. Returns `{ key }` when it issues a new key. |
| `GET /reminders` | This device's reminders. |
| `PUT /reminders/{mediaId}` | Creates or updates a reminder, with body `{ leadMinutes, releaseType }`. Uses the same validation as the signed-in endpoint. 404 for an unknown show, 409 past the 200 cap. |
| `DELETE /reminders/{mediaId}` | Removes a reminder. |
| `POST /test` | Sends a test notification to this device. |

The signed-in side gains `POST /api/auth/push/claim-device`, sent with `X-Device-Key`. See "On
sign-in" below.

### Sending

- **Which reminders:** the existing every-30-seconds reminder job also runs guest reminders. It
  uses the same windows and `DueEpisodeSelector`, and the same message text, tag and TTL as
  signed-in push.
- **Candidates:** they come from two queries that mirror today's JAPAN and SUB/DUB queries, minus
  the "still follows" check. The server can't see guest follows, which live in the browser.
- **Pruned shows:** reminders for shows pruned from `media` simply match nothing.
- **Gone devices:** a push service answering 404 or 410 deletes the device and its reminders.
- **`WebPushService`:** the sending core is pulled out as
  `send(endpoint, p256dh, auth, message, ttl)`, so devices and user subscriptions share it.
  Behaviour for user subscriptions doesn't change.

### On sign-in

After the guest follows import, the frontend calls `claim-device` when it holds a device key. The
server then:
1. Moves each guest reminder into the user's reminders. An existing reminder wins, the same as
   follows. Push is turned on, and the show is added to the user's follows if it's missing,
   because signed-in reminders only fire for followed shows.
2. Moves the device's push subscription into `push_subscription`, upserting by endpoint.
3. Deletes the guest device.

It's idempotent. The browser forgets the key only after it succeeds.

When a signed-in user subscribes an endpoint that a guest device also holds, the guest device is
deleted, so one browser is never notified twice.

### Frontend

- **The menu:** the Remind me menu's third option becomes **Phone notifications · No account
  needed**.
- **When tapped:** it opens the existing reminder dialog in guest mode:
  - The same "Remind me for" and "Remind me" choices as signed-in users.
  - "Where" shows only "Browser notification". Bell and Discord are hidden.
  - It keeps the iPhone note: "For notifications on iPhone or iPad, add this site to your Home
    Screen…".
- **Saving:**
  1. Asks for notification permission.
  2. Subscribes the browser and registers the device.
  3. Saves the reminder.
  4. Also follows the show in this browser, matching the signed-in rule.
  5. Tracks `push_reminder_set` with `{ media_id, signed_in: false }`.
- **Remind me shows "Reminder set ✓"** when the show has a calendar subscription or a guest
  reminder. Guest reminders are loaded with `GET /reminders` when a device key exists.
- **Blocked notifications:** the dialog shows the same message signed-in users see today.

## Testing

- **Backend:**
  - Device registration: new, refresh, lost key, rejected hosts.
  - Reminder CRUD: auth by key, the 200 cap, unknown show.
  - Guest dispatch: due and not due, dedupe, sub and dub, a gone device deleted.
  - claim-device: merge rules and idempotence.
  - A signed-in subscribe removes a guest device holding the same endpoint.
  - Integration test against the local Postgres for the dedupe insert and the cascades.
- **Frontend:**
  - The guest push service: permission denied, device key stored, header sent.
  - The dialog in guest mode.
  - The menu option.
  - The claim on sign-in.
- **In the browser:** with the local backend and VAPID keys, allow notifications, set an
  "at airing" reminder on a show airing in the next few minutes (or use Test), and see the push
  arrive.

## Left to the builder

- Package names, following `services/notifications`.
- Exact dialog copy beyond what's quoted above, in the site's tone.
