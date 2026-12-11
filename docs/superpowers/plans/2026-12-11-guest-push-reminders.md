# Phone Reminders Without an Account — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Signed-out visitors set push reminders on a show page with no account. The reminders merge into their account if they sign in later.

**Architecture:**
- A browser's push subscription becomes a `guest_device` row, which a secret device key (hashed on the server) authenticates.
- Guest reminders live in `guest_reminder`, and a `guest_push_sent` row dedupes each send.
- The existing 30-second reminder job also runs a `GuestReminderDispatchService`. It shares message building and the HTTP push core with the signed-in path.
- On sign-in, the frontend calls `claim-device` to move everything into the account.

**Tech Stack:** Spring Boot (Java 25, Hibernate `ddl-auto=update`, JdbcTemplate, Mockito/JUnit 5), Angular 20 (signals, Material dialog, Karma/Jasmine).

**Spec:** `docs/superpowers/specs/2026-12-11-guest-push-reminders-design.md`

## Global Constraints

- **No hidden accounts:** nothing in this plan writes to `app_user`.
- **Device key:** 32 random bytes (`SecureRandom`), base64url without padding. The server stores only its SHA-256, as lowercase hex (64 characters).
- **Browser storage:** the key lives in localStorage `alc.deviceKey` and is sent as the `X-Device-Key` header.
- **Caps:**
  - 200 guest reminders per device; past the cap the answer is 409 `{"error":"Reminder limit reached"}`.
  - Endpoint up to 2048 characters, the same as `push_subscription`.
- **Validation matches signed-in:**
  - Lead time is 0..`ReminderEntity.MAX_LEAD_MINUTES` (1440).
  - Release type is one of `ReminderEntity.RELEASE_TYPES`.
  - The error texts match `ReminderController.save`.
- **One table per endpoint:** a push endpoint lives in exactly one of `push_subscription` and `guest_device`, so one browser is never pushed twice.
  - Guest registration deletes a `push_subscription` row with the same endpoint.
  - A signed-in subscribe deletes a `guest_device` row with the same endpoint.
- **RLS:** new tables get RLS enabled, with no policies, through `SchemaMigrations`: `ALTER TABLE <t> ENABLE ROW LEVEL SECURITY` for `guest_device`, `guest_reminder` and `guest_push_sent`.
- **`guest_push_sent` retention:** 90 days, removed by the existing daily `EpisodeReminderJob.cleanUp`.
- **Push content matches signed-in push:** the same message text, tag, TTL and urgency.
- **Copy:**
  - The menu item reads **"Phone notifications"** with the subline **"No account needed"**.
  - The guest dialog keeps the existing iPhone Home Screen note.
- **Analytics:** the event `push_reminder_set` with `{ media_id, signed_in }`.
- **Commits:** never add Co-Authored-By or "Generated with Claude Code" lines.
- **Backend test command** (from `animeCountdownBackend/`):
  `while IFS='=' read -r k v; do export "$k=$v"; done < <(grep -E '^[A-Za-z_][A-Za-z0-9_]*=' .env); ./mvnw -q test`
- **Frontend test command** (from `animeCountdownApp/`): `npx ng test --watch=false --browsers=ChromeHeadless`

## Review Focus

1. **Signed in, then signed out on the same browser, then a guest reminder:** the endpoint must not stay in both tables, or the person gets two pushes for one episode. Test `registerTakesEndpointFromSignedInSubscription` in Task 2.
2. **Notification permission denied or dismissed during a guest save:** no reminder is saved, and the dialog shows the blocked message. Test `guestSaveWithoutPermissionSavesNothing` in Task 5.
3. **localStorage throws (Safari private mode, storage full):** the guest flow still works and never throws. Without a stored key, the server re-issues one by endpoint. Test `survivesStorageThatThrows` in Task 5.
4. **A show pruned from `media` before a claim:** the claim skips that reminder, has no 500, and still moves the device. Test `claimSkipsPrunedShow` in Task 4.
5. **The push service answers 410 for one device during dispatch:** that device and its reminders are deleted, and the other devices still get their pushes. Test `goneDeviceIsDeletedAndOthersStillSent` in Task 3.

---

### Task 1: Shared push core, guest tables and repositories

**Files:**
- Modify: `animeCountdownBackend/src/main/java/com/Toine/animeCountdownBackend/services/notifications/WebPushService.java`
- Modify: `.../controllers/PushSubscriptionController.java` (validate delegates)
- Modify: `.../services/notifications/ReminderDispatchService.java` (use `EpisodePush`)
- Create: `.../services/notifications/EpisodePush.java`
- Create: `.../models/postgreEntities/GuestDeviceEntity.java`, `GuestReminderEntity.java`
- Create: `.../repositories/GuestDeviceRepository.java`, `GuestReminderRepository.java`, `GuestPushSentRepository.java`
- Modify: `.../config/SchemaMigrations.java` (RLS lines)
- Test: `.../services/notifications/WebPushServiceTest.java`, `EpisodePushTest.java`

**Interfaces:**
- **Produces, `WebPushService`:**
  - `Result sendTo(String endpoint, String p256dh, String auth, PushMessage message, Duration ttl)`: pure HTTP send with no repository side effects. It returns `SENT`, `GONE` (404/410) or `FAILED`.
  - `send(PushSubscriptionEntity, …)` now calls `sendTo` and keeps its bookkeeping: it saves `lastSuccessAt` on SENT and deletes the row on GONE.
  - `String subscriptionError(String endpoint, String p256dh, String auth)` returns null when valid. Otherwise it returns the exact error strings `PushSubscriptionController.validate` returns today, and `validate` delegates to it.
- **Produces, `EpisodePush`:**
  - `record EpisodePush(PushMessage message, Duration ttl, String kind)` with `static EpisodePush of(ReminderCandidate c, Instant now)`.
  - It builds the title, message, path, cover, tag (`m{id}e{ep}` plus `s`/`d`), TTL (airing plus 1h, at least 5 minutes) and kind exactly as `ReminderDispatchService.deliver` does today.
  - It also exposes the primary stream for callers that need it, as `EpisodePush.stream(c)` returning `ReleaseTimes.Stream` or null.
  - `deliver` uses it.
- **Produces, entities:**
  - `GuestDeviceEntity`: `id`, `tokenHash` (unique, length 64), `endpoint` (unique, 2048), `p256dh` (128), `auth` (64), `expirationTime`, `createdAt`, `lastSeenAt`, `lastSuccessAt`.
  - `GuestReminderEntity`: `id`, `device` (ManyToOne LAZY, `@OnDelete(CASCADE)`), `mediaId`, `leadMinutes`, `releaseType` (8, default `JAPAN`), `createdAt`. Unique on `(device_id, media_id)`, and indexed on `media_id`.
  - `guest_push_sent` gets no entity. It's created in `SchemaMigrations` with:

    ```sql
    CREATE TABLE IF NOT EXISTS guest_push_sent (device_id bigint NOT NULL REFERENCES guest_device(id) ON DELETE CASCADE, media_id bigint NOT NULL, episode int NOT NULL, kind varchar(16) NOT NULL, sent_at timestamptz NOT NULL, PRIMARY KEY (device_id, media_id, episode, kind))
    ```

- **Produces, `GuestDeviceRepository`:**
  - `Optional<GuestDeviceEntity> findByTokenHash(String)`
  - `Optional<GuestDeviceEntity> findByEndpoint(String)`
  - `int deleteByEndpoint(String)` (`@Modifying @Transactional`)
  - `int deleteExpired(Instant now)`
- **Produces, `GuestReminderRepository`:**
  - `List<GuestReminderEntity> findByDevice_IdOrderByCreatedAtDesc(Long)`
  - `Optional<GuestReminderEntity> findByDevice_IdAndMediaId(Long, Long)`
  - `long countByDevice_Id(Long)`
  - `int deleteByDeviceAndMedia(Long deviceId, Long mediaId)`
  - `findCandidates(from, to)` and `findReleaseCandidates(from, to)`. They return `ReminderCandidate`, with the **device id in the `userId` slot**, `pushEnabled=true` and `discordEnabled=false`. They copy `ReminderRepository`'s two queries minus the follows `EXISTS`.
- **Produces, `GuestPushSentRepository`** (plain `@Repository` on JdbcTemplate):
  - `int insertIfAbsent(long deviceId, long mediaId, int episode, String kind, Instant sentAt)` uses `ON CONFLICT DO NOTHING`.
  - `int deleteOlderThan(Instant cutoff)`.

- [ ] **Step 1: Write the failing tests**
  - `WebPushServiceTest.sendToReportsGoneWithoutTouchingRepository`: stub HTTP 410, call `sendTo(...)`, and expect `GONE` with `verifyNoInteractions(subscriptionRepository)`.
  - `WebPushServiceTest.subscriptionErrorRejectsUnknownHost`: expect `"Unsupported push service"` for `https://evil.example/x`.
  - `EpisodePushTest.japanTagAndTtl`: a candidate for media 10, ep 5, airing at NOW+15m gives tag `m10e5`, TTL 75 minutes, kind `EPISODE`, and the path from `Slugs.animePath(10, "Frieren")`.
  - `EpisodePushTest.subTagSuffixAndMinimumTtl`: a SUB candidate airing at NOW-58m gives tag `m10e5s` and a TTL of 5 minutes.
- [ ] **Step 2: Run them to see them fail**
  - Run: the backend test command with `-Dtest='WebPushServiceTest,EpisodePushTest'`
  - Expected: a compilation failure, because `sendTo`, `subscriptionError` and `EpisodePush` don't exist.
- [ ] **Step 3: Implement the interfaces above**
  - Also add the three RLS lines and the `guest_push_sent` CREATE to `SchemaMigrations`'s statement list. Order matters: the CREATE comes after Hibernate has made `guest_device`, which holds because migrations run after schema update.
- [ ] **Step 4: Run them and the existing dispatch tests**
  - Run: the backend test command with `-Dtest='WebPushServiceTest,EpisodePushTest,ReminderDispatchServiceTest'`
  - Expected: PASS. `ReminderDispatchServiceTest` passing unchanged proves `deliver` behaves the same.
- [ ] **Step 5: Commit**
  - `git commit -m "Share the push core and add guest device tables"`

### Task 2: Guest device registration and reminder endpoints

**Files:**
- Create: `.../services/notifications/GuestDeviceService.java`
- Create: `.../controllers/GuestPushController.java`
- Test: `.../services/notifications/GuestDeviceServiceTest.java`, `.../controllers/GuestPushControllerTest.java`

**Interfaces:**
- **Consumes:** Task 1's repositories, `WebPushService.subscriptionError`, `sendTo`.
- **Produces, `GuestDeviceService`:**
  - `record Registration(GuestDeviceEntity device, String newKey)`. `newKey` is null when the presented key was valid.
  - `Registration register(String presentedKey, String endpoint, String p256dh, String auth, Instant expiration)`, `@Transactional`:
    1. If the presented key matches a device, update that device, including a changed endpoint. Any other guest device holding the new endpoint is deleted first.
    2. Otherwise, if the endpoint exists, issue a new key for that device.
    3. Otherwise, create a device with a new key.
    4. Always delete a `push_subscription` row with the same endpoint, via `PushSubscriptionRepository.deleteByEndpoint(String)`. Add that method if it's missing.
  - `Optional<GuestDeviceEntity> authenticate(String key)`: hashes the key, looks it up and sets `lastSeenAt=now`. A null or blank key gives empty.
  - `static String hash(String key)`
- **Produces, `GuestPushController`, `@RequestMapping("/api/guest/push")`:**
  - `POST /device`, with body `{endpoint, expirationTime, keys:{p256dh, auth}}` (reuse `PushSubscriptionController.SubscriptionRequest`):
    - 503 when push is disabled
    - 400 `{error}` from `subscriptionError`
    - 200 `{key}` when a key was issued, or `{}` otherwise
  - `GET /reminders` returns `[{mediaId, leadMinutes, releaseType}]`.
  - `PUT /reminders/{mediaId}`, with body `{leadMinutes, releaseType}`:
    - 400 for lead or type
    - 404 `{"error":"Show not found"}`
    - 409 past 200 (counted only when creating)
    - 200 with the dto otherwise
    - A duplicate-insert race is handled like `ReminderController.save`.
  - `DELETE /reminders/{mediaId}` returns 204.
  - `POST /test` sends "Test notification" / "Episode reminders will look like this." to the device and returns `{sent: 0|1}`. A GONE result deletes the device.
  - Every reminder or test route without a valid `X-Device-Key` gets 401.

- [ ] **Step 1: Write the failing tests** (Mockito, in the style of `CalendarFeedControllerTest`):
  - **`GuestDeviceServiceTest`:**
    - `newEndpointGetsDeviceAndKey`: `newKey` is non-null, and the saved `tokenHash` equals `hash(newKey)` and is 64 characters.
    - `validKeyRefreshesWithoutNewKey`
    - `lostKeyKnownEndpointReissuesKeyForSameDevice`: same device id, new hash.
    - `validKeyNewEndpointMovesDevice`
    - `registerTakesEndpointFromSignedInSubscription`: verifies `pushSubscriptionRepository.deleteByEndpoint(endpoint)`.
    - `blankKeyDoesNotAuthenticate`
  - **`GuestPushControllerTest`:**
    - `deviceRejectsUnsupportedHost` (400)
    - `remindersNeedDeviceKey` (401 without the header)
    - `saveRejectsLeadOver1440` (400)
    - `saveUnknownShowIs404`
    - `saveOverCapIs409`: count 200, no existing reminder.
    - `saveExistingAtCapUpdates` (200)
    - `deleteIs204`
- [ ] **Step 2: Run them to see them fail**
  - Run: the backend test command with `-Dtest='GuestDeviceServiceTest,GuestPushControllerTest'`
  - Expected: compilation failure.
- [ ] **Step 3: Implement `GuestDeviceService` and `GuestPushController` as above.**
- [ ] **Step 4: Run the tests**
  - Expected: PASS.
- [ ] **Step 5: Commit**
  - `git commit -m "Let browsers register for push and save reminders without an account"`

### Task 3: Sending guest reminders

**Files:**
- Create: `.../services/notifications/GuestReminderDispatchService.java`
- Modify: `.../services/notifications/EpisodeReminderJob.java` (call it after `dispatchDue`, in its own try/catch; in `cleanUp`, also `guestPushSentRepository.deleteOlderThan(now - 90d)` and `guestDeviceRepository.deleteExpired(now)`)
- Test: `.../services/notifications/GuestReminderDispatchServiceTest.java`

**Interfaces:**
- **Consumes:** `GuestReminderRepository.findCandidates`, `findReleaseCandidates`, `GuestPushSentRepository.insertIfAbsent`, `GuestDeviceRepository`, `WebPushService.sendTo`, `EpisodePush.of`.
- **Produces:** `int dispatchDue(Instant now)`.
  - It uses the same `DueEpisodeSelector(interval, grace)` construction and properties as `ReminderDispatchService`.
  - For each due candidate:
    1. Run `insertIfAbsent(deviceId, mediaId, episode, kind, now)`; on 0, skip.
    2. Load the device, then call `sendTo`.
    3. On SENT, set `lastSuccessAt`. On GONE, delete the device, which cascades its reminders and sent rows.
  - A RuntimeException on one candidate is logged and doesn't stop the others.
  - The return value counts inserted rows.

- [ ] **Step 1: Write the failing tests:**
  - `sendsDueGuestReminderOnce`: the second `dispatchDue` with `insertIfAbsent` returning 0 sends nothing, and `sendTo` is called once with tag `m10e5`.
  - `notDueIsSkipped`: lead 0, airing at NOW+10m.
  - `subReleaseUsesSubKind`: `insertIfAbsent(..., "EPISODE_SUB", ...)`. Use the constant `NotificationEntity.KIND_EPISODE_SUB`.
  - `goneDeviceIsDeletedAndOthersStillSent`: device 1 is GONE and device 2 is SENT. Expect `delete(device1)` and two `sendTo` calls.
  - `disabledPushSendsNothing`: when `isEnabled()` is false, nothing is inserted.
- [ ] **Step 2: Run them to see them fail**
  - Expected: compilation failure.
- [ ] **Step 3: Implement `dispatchDue` and the job wiring.**
- [ ] **Step 4: Run the tests plus `ReminderDispatchServiceTest`**
  - Expected: PASS.
- [ ] **Step 5: Integration check against the local Postgres**
  - Add `GuestPushIntegrationTest`, modeled on `FollowingScopingIntegrationTest`'s `@SpringBootTest` setup:
    - `insertIfAbsentDedupes`: 1, then 0.
    - `deletingDeviceCascadesRemindersAndSent`
  - Run: the backend test command with `-Dtest=GuestPushIntegrationTest`
  - Expected: PASS.
- [ ] **Step 6: Commit**
  - `git commit -m "Send episode reminders to guest devices"`

### Task 4: Claim on sign-in, and one table per endpoint

**Files:**
- Modify: `.../services/notifications/GuestDeviceService.java` (add `claim`)
- Modify: `.../controllers/PushSubscriptionController.java` (add `POST /claim-device`; `subscribe` deletes the guest device with the same endpoint)
- Test: `GuestDeviceServiceTest`, plus a new `.../controllers/PushSubscriptionControllerTest.java`

**Interfaces:**
- **Produces:** `int claim(Long userId, String key)`, `@Transactional`. It returns the number of reminders moved. An unknown or blank key gives 0 and changes nothing (idempotent). For a known device:
  1. **Reminders:** for each guest reminder, skip it if `media` no longer has the show. Skip it if the user already has a reminder for that show, since the existing one wins. Otherwise save a `ReminderEntity`: same lead and release type, `pushEnabled=true`, `discordEnabled=false`.
  2. **Follows:** add a `FavoriteMediaEntity` if it's missing, with the same logic as `ReminderController.ensureFollowing`. Move that helper into a shared `FollowEnsurer` `@Component` that both use.
  3. **Subscription:** upsert the device's subscription into `push_subscription` by endpoint for that user.
  4. **Device:** delete the guest device.
- **Produces:** `POST /api/auth/push/claim-device`, with header `X-Device-Key`. It returns 200 `{claimed: n}`, or 401 when not signed in.

- [ ] **Step 1: Write the failing tests:**
  - `claimMovesRemindersFollowsAndSubscription`
  - `claimKeepsExistingUserReminder`: lead stays at the user's value.
  - `claimSkipsPrunedShow`: no exception. The device is still deleted, and the subscription still moves.
  - `claimUnknownKeyIsNoOp`: returns 0, with no saves.
  - `PushSubscriptionControllerTest.subscribeRemovesGuestDeviceWithSameEndpoint`
- [ ] **Step 2: Run them to see them fail**
  - Expected: compilation failure.
- [ ] **Step 3: Implement `claim`, `FollowEnsurer`, the endpoint and the subscribe change.**
- [ ] **Step 4: Run the full backend suite**
  - Run: the backend test command
  - Expected: all pass. That was 273 before this plan, and the count grows with each task.
- [ ] **Step 5: Commit**
  - `git commit -m "Move guest reminders into the account on sign-in"`

### Task 5: Frontend guest push service and guest dialog

**Files:**
- Create: `animeCountdownApp/src/app/services/notifications/guest-push.service.ts` (+ `.spec.ts`)
- Modify: `services/notifications/push.service.ts`: when signed out, `enable()` calls `guestPush.register(subscription.toJSON())` instead of posting to `auth/push/subscribe`.
- Modify: `services/notifications/reminder-dialog.service.ts`: guests open `ReminderDialogComponent` with `{...data, guest: true}`, not sign-in.
- Modify: `shared-components/reminder-dialog/reminder-dialog.component.ts/.html` (guest mode, analytics)
- Create: `shared-components/reminder-dialog/reminder-dialog.component.spec.ts`

**Interfaces:**
- **Produces, `GuestPushService`** (`providedIn: 'root'`):
  - `DEVICE_KEY = 'alc.deviceKey'`
  - `hasDevice(): boolean`
  - `reminders: Signal<GuestReminder[]>`, where `GuestReminder = { mediaId: number; leadMinutes: number; releaseType: ReleaseType }`
  - `has(mediaId): boolean`
  - `register(sub: PushSubscriptionJSON): Promise<void>`: POSTs `guest/push/device` with `X-Device-Key` when a key exists, and stores a returned `key`.
  - `loadReminders(): Promise<void>`: does nothing without a key.
  - `save(mediaId, {leadMinutes, releaseType}): Promise<void>`
  - `remove(mediaId): Promise<void>`
  - `claim(): Promise<void>`: POSTs `auth/push/claim-device`. The key is forgotten only on success.
  - Rules: localStorage is touched only in the browser, inside try/catch. The service never throws because of storage.
- **Produces:** `ReminderDialogData` gains `guest?: boolean`.
- **Guest dialog:**
  - **Loading:** it reads the existing reminder from `GuestPushService.reminders` after `loadReminders()`.
  - **Options:**
    - The bell and Discord rows are hidden.
    - "Browser notification" is shown and fixed on, not a toggle.
    - The iPhone note is shown.
  - **Save:**
    - If `push.state() !== 'on'`, await `push.enable()`. Unless the result is `'on'`, show the existing blocked or unavailable message and stop, saving nothing.
    - Then `guestPush.save`, then `following.follow(mediaId)` if not already following, then a snackbar "Reminder set for {title}.".
  - **Remove:** `guestPush.remove`.
  - **Both modes:** a successful save tracks `push_reminder_set {media_id, signed_in}`.

- [ ] **Step 1: Write the failing tests**
  - **`guest-push.service.spec`** (HttpTestingController):
    - `storesIssuedKey`
    - `sendsKeyHeaderOnLaterCalls`
    - `claimForgetsKeyOnlyOnSuccess`: a 500 keeps it, a 200 clears it.
    - `survivesStorageThatThrows`: spy `localStorage.getItem`/`setItem` to throw, and `register` still resolves.
  - **`reminder-dialog.component.spec`** (stub services):
    - `guestModeHidesBellAndDiscord`
    - `guestSaveWithoutPermissionSavesNothing`: `enable()` resolves `'denied'`, so `guestPush.save` is not called and the blocked text is shown.
    - `guestSaveSavesFollowsAndTracks`
  - **`reminder-dialog.service` behaviour**, inside the dialog spec or a small new spec:
    - `guestOpensReminderDialogNotSignIn`
- [ ] **Step 2: Run them to see them fail**
  - Run: the frontend test command
  - Expected: compilation errors for the missing service and field.
- [ ] **Step 3: Implement as above.**
- [ ] **Step 4: Run the tests**
  - Run: the frontend test command
  - Expected: all pass.
- [ ] **Step 5: Commit**
  - `git commit -m "Guest mode for the reminder dialog"`

### Task 6: Remind me menu, set state, claim on sign-in, and browser check

**Files:**
- Modify: `media-info/remind-me/remind-me.component.ts/.html/.spec.ts`
- Modify: `services/notifications/guest-push.service.ts`: a constructor effect; when `auth.user()` turns non-null and `hasDevice()`, `claim()`, then `following.load()` (subscribe and ignore errors).

**Interfaces:**
- **Consumes:** `GuestPushService.has/loadReminders/claim`, `ReminderDialogService.open`.
- **Produces, RemindMe for guests:**
  - The third menu item's `.item-title` is "Phone notifications" and its `.item-sub` is "No account needed".
  - Its click runs `openPhone()`, which opens `ReminderDialogService.open({mediaId, title, nextEpisode})` and then calls `guestPush.loadReminders()` after close.
  - `isSet` is true when `calendarSubs.has(id) || guestPush.has(id)`.
  - On init in the browser, `loadReminders()` runs when `hasDevice()`.
  - `signIn()` and the old `sign_in_prompt` tracking for this item are removed.

- [ ] **Step 1: Update and add spec tests**
  - `offers guests Google, Apple/Outlook and phone`: the titles stay and the third sub is "No account needed".
  - `phoneOptionOpensReminderDialog`
  - `guestReminderShowsReminderSet`: stub `has(10)` as true, and expect "Reminder set ✓".
  - `guest-push.service.spec`: `claimsOnSignIn`.
- [ ] **Step 2: Run them to see them fail**
  - Run: the frontend test command
  - Expected: the new tests fail.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run all frontend tests and the build**
  - Run: the frontend test command, then `npx ng build`
  - Expected: all pass, and the build succeeds. A budget warning is allowed; a budget error is not.
- [ ] **Step 5: Check in the browser**
  - Start the local backend (dev profile, `.env` loaded, needs VAPID keys) and the `frontend` preview.
  - Signed out, at 375×812:
    1. Open a show page and pick Remind me → Phone notifications.
    2. The dialog shows no bell or Discord. Save.
    3. `localStorage['alc.deviceKey']` is set, and the button reads "Reminder set ✓".
    4. `psql` shows one `guest_device` and one `guest_reminder`.
    5. `POST /api/guest/push/test` with the key returns `{sent:1}`, or `{sent:0}` when the preview browser has no push service. Note which.
- [ ] **Step 6: Commit**
  - `git commit -m "Phone reminders without an account from the Remind me menu"`
