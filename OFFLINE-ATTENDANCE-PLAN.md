# Offline Attendance — Implementation Plan

Status: **plan only.** No application code is changed by this document.

Scope: making roll-call work with no connection, and syncing it later — safely, with an off
switch. It is based on reading `static/js/sw.js`, `templates/base.html`, `static/js/mark.js`
and the save route (`/api/save` in `routes.py`, which calls `store.apply_marks`).

---

## 1. What exists now, and why it doesn't run

**Already written**

- `static/js/sw.js` — a service worker with:
  - install/activate: caches a small app shell, deletes caches from older versions;
  - fetch: skips non-GET, cross-origin, and `/api/`, `/save`, `/import`; serves static assets
    cache-first and pages network-first, falling back to the cached copy, then to `/`;
  - background sync: listens for the `attendance-sync` tag and calls `syncAttendance()`;
  - `syncAttendance()`: reads queued items from IndexedDB (`AttendanceDB` → `pending`), asks a
    live page for the current CSRF token over a `MessageChannel`, POSTs each item with that
    token, and deletes the item only after an OK response.
- `templates/base.html` — registers the worker on `load` and answers the worker's
  `csrf-token-request` message with the token from the page's meta tag.
- `static/js/mark.js` — saves through `/api/save`; if the request fails while offline it keeps a
  browser-local draft (`localStorage`, key `attendance_draft_<subject>_<section>_<date>`), shows
  "Saved offline", and retries from the open page when the browser comes back online.
- `/api/save` — validates the payload, then upserts each mark per enrollment and class session
  (one row per student per date), deletes marks sent as cleared, and returns `{ok, saved}`.

**Why none of it runs today**

1. **Wrong URL.** `base.html` registers `url_for('static', filename='sw.js')` →
   `/static/sw.js`, and `mark.js` registers `/static/sw.js` too. The file is
   `static/js/sw.js`, so both registrations 404 and no worker is ever installed.
2. **Scope, even with the right file.** A worker served from `/static/js/` may only control
   `/static/js/` unless its response carries `Service-Worker-Allowed: /`. The static route sends
   no such header, so registering it with `{scope: '/'}` would be rejected.
3. **The install step would fail anyway.** The worker's precache list includes `/manifest.json`,
   which returns 404 (the manifest is at `/static/manifest.json`). `cache.addAll` rejects if
   any URL fails, so installation would abort and the worker would never activate even after
   the URL and scope are fixed.
4. **No queue producer.** Nothing writes to the IndexedDB `pending` store — the worker only
   reads and deletes (`getPendingAttendance`, `deletePendingAttendance`; there is no add/put
   helper anywhere), and `mark.js` writes only its `localStorage` draft. Nothing calls
   `registration.sync.register('attendance-sync')` either, so the sync handler never fires.
5. **Data retention by design of the cache.** The page strategies cache rendered HTML for
   `/mark`, `/records`, `/students`, `/lookup` and `/dashboard`; that HTML contains class
   rosters. On a shared machine those copies survive logout.

So the pieces were sketched, but the chain page → queue → background sync → server is not
connected at any link.

---

## 2. Serving the worker so its scope covers the site

Goal: one registration, `/sw.js`, scope `/`, correct headers.

Plan:

- Add a tiny top-level route (`GET /sw.js`) that returns the worker source with
  `Content-Type: text/javascript`, `Service-Worker-Allowed: /`, and no-cache cache headers
  (the app-wide `after_request` policy currently forces `Cache-Control: no-store`, which is
  stricter and also fine). Keep the source in `static/js/sw.js` and have the route send
  it, rather than keeping a second copy that can drift.
- Register exactly once, from `base.html`, at `/sw.js` with `{scope: '/'}`. Remove the
  duplicate registration in `mark.js`.
- Fix the install precache list (point `/manifest.json` at `/static/manifest.json`, and drop or
  correct any other missing entry) so `cache.addAll` cannot reject installation.
- Keep a version string in the worker (the cache name already has one) and keep the
  activate-time deletion of older caches.
- Do not change what is cached in this step; that is step 7.

**Test:** `GET /sw.js` returns 200, `text/javascript`, and `Service-Worker-Allowed: /`; the
rendered pages contain no registration of `/static/sw.js`; a browser check shows one
registration with scope `/` (manual, not a pytest assertion).

**Off switch:** a config flag (e.g. `ATTENDANCE_OFFLINE=0`) makes the route return 404 and the
template skip the registration script. Existing installs are removed with the unregister
snippet in §8.

---

## 3. Queuing attendance offline and syncing later

Goal: pressing Save while offline creates a durable queue item that survives closing the tab,
and the queue drains when the connection returns.

Plan:

- **Producer (page).** In `mark.js`, when the save request fails because the browser is
  offline, write the same payload the route expects — subject, section, date, topic, marks,
  plus a client-generated `clientId` and `queuedAt` — into the worker's `AttendanceDB`
  `pending` store (one object store, auto-increment key already defined). Keep the existing
  `localStorage` draft as a crash-safety copy, not as the queue.
- **Trigger.** After writing, call `registration.sync.register('attendance-sync')` when
  Background Sync is available. Fallback for browsers without it: post a `flush-queue` message
  to the worker on the `online` event, and expose a small "Sync now" button with a pending
  count.
- **Consumer (worker).** `syncAttendance()` already reads the queue; add the missing pieces:
  keep the CSRF token exchange, stop on the first non-OK/expired-session response (keep the
  item), and delete only after an OK. Add a maximum age and a maximum queue length so a stale
  queue cannot grow forever.
- **UI.** Show "N saved on this device — waiting to sync" on the marking page and a per-item
  result after a flush.

**Test:** with the route mocked to fail once, a save creates exactly one queue item; going
online drains it and the item disappears; closing and reopening the page still shows the
pending item (IndexedDB, not just memory). Browser-level checks are manual; pytest can cover
the server contract and a static check that the producer writes to the same store name the
worker reads.

**Off switch:** `window.OFFLINE_QUEUE_ENABLED = false` (rendered from config) makes the page
save normally and never write a queue item; the worker ignores `flush-queue`.

---

## 4. Expired logins and CSRF tokens at sync time

Facts today: the session lasts 12 hours, the CSRF token lives in the page meta tag and is
replaced on each sign-in, and the worker's only source of a token is a live page answering its
message. If the session has expired, the flush gets a 401/redirect.

Plan:

- **Queue no tokens.** Queue items carry only attendance data. The token is fetched at flush
  time from the live page (the existing `MessageChannel` exchange), never stored.
- **Flush only with a live page.** If no window is open, do nothing and leave the queue
  intact; the next visit flushes. This avoids needing credentials in the worker.
- **Handle 401/403 explicitly.** On an auth failure the worker stops, keeps every item, and
  tells the page "sign in to finish syncing". After re-login the flush is retried
  automatically (or by the Sync now button).
- **Do not retry loops.** Back off after an auth failure until a new sign-in or a user action.
- **Never store a password or a long-lived token** in IndexedDB, `localStorage`, or the worker.

**Test:** expire the session (clear the cookie in a test client), attempt a flush → the server
refuses, the queue is unchanged and marked "needs sign-in"; after a fresh login the same items
flush successfully. Add a unit-level test that a queued item contains no token field.

**Off switch:** the queue can always be cleared from the UI; disabling the queue feature
leaves existing items readable so they can be exported or discarded.

---

## 5. Conflicts and duplicate saves

Facts today: `/api/save` replaces the value of each addressed cell for a subject/section/date
(upsert) and deletes cells sent as cleared. There is no per-date version. So last write wins
across devices, and the same queue item replayed twice is harmless for the data (upsert), but a
stale queued edit can overwrite a newer one from another device.

Plan:

- **Duplicates.** Deduplicate the queue by `(subject, section, date)`, keeping the newest
  item; replaying an item must not create a second row (already true). Delete an item only
  after an OK, and make the flush idempotent by `clientId` (server can ignore a `clientId` it
  has already recorded, or the client can drop duplicates before sending).
- **Conflicts.** Record `queuedAt` and, server-side, the last edit time per class session.
  At flush: if the server's session is newer than `queuedAt`, do not silently overwrite — mark
  the item "conflict" and show both values for the teacher to choose. This needs a small
  server addition (an `updated_at` on session/attendance writes); it is the only point in this
  plan that changes the data model.
- **Ordering.** Flush oldest-first per subject/section/date so the last offline edit wins over
  earlier ones from the same device.

**Test:** replaying the same queue item twice leaves one attendance row and one change-log
entry; a simulated conflict (server edit newer than the queued item) surfaces a conflict state
instead of overwriting; deduplication keeps only the newest item per date.

**Off switch:** conflict handling can be disabled with a server flag that keeps the current
last-write-wins behaviour, without touching queue format.

---

## 6. Not leaving student data on shared devices (including after logout)

Facts today: the draft key is `attendance_draft_<subject>_<section>_<date>` — not tied to an
account — and `localStorage` survives logout. The worker's page cache stores rendered HTML for
marking/records/students/lookup pages, which contains rosters. A queue in IndexedDB would add
another copy.

Plan:

- **Scope storage to the account.** Include the teacher/account id in draft and queue keys,
  and only show/clear entries for the signed-in account.
- **Clear on logout.** Server logout already ends the session; add a client step on the way out
  (and on the login page) that deletes that account's drafts, the `AttendanceDB` `pending`
  store, and the app's Cache Storage entries.
- **Do not cache personalised pages.** Restrict the worker to the app shell (static CSS/JS/
  icons) plus a generic offline page. Rosters stay in the page and the queue, which are cleared
  on logout, rather than in the shared HTTP cache.
- **Expire and expose.** Give queued items a maximum age (suggest 7 days) and a visible
  "clear offline data on this device" action. If the queue is not empty at logout, warn and
  offer Sync now / Download / Discard rather than silently dropping or silently keeping it.
- **Failure case.** If the device is lost or shared before cleanup, the only copy is local;
  keeping queue lifetime short limits the window.

**Test:** after logout, `localStorage`, IndexedDB (`pending`) and Cache Storage contain no
roster names or marks for that account; a page reload cannot render a cached roster; a non-empty
queue asks before logout.

**Off switch:** this cleanup should be part of logout unconditionally, even if the queue
feature is disabled later — it is not an optional flag.

---

## 7. Caching strategy detail (folded into the steps)

The current network-first page cache is what makes the marking page open offline, but it is
also what keeps rosters on disk. The plan keeps offline opening by caching an app shell and a
generic offline page, and by letting the marking page render from a roster the page already
received (while signed in) instead of from cached HTML.

---

## 8. Small steps, each with a test and an off switch

Each step is independently shippable and revertible.

| # | Step | Test | Off switch |
|---|---|---|---|
| 1 | Serve worker at `/sw.js` with `Service-Worker-Allowed: /` | pytest: 200, JS content type, header present | config flag returns 404 and skips registration |
| 2 | One registration only, from `base.html`, at `/sw.js` | static test: no `/static/sw.js` on any page | remove the script block / flag |
| 3 | Queue producer writes to `AttendanceDB` `pending` | browser: offline save adds exactly one item; static test: store name matches worker | `OFFLINE_QUEUE_ENABLED` false |
| 4 | Flush on `online` + `flush-queue` message, manual button | browser: queue drains, count updates | worker ignores message |
| 5 | Register `attendance-sync` when supported | browser: background sync triggers a flush | skip the `register()` call |
| 6 | Auth handling at flush (401/403 keeps items) | pytest: expired session keeps queue; after login drains | disable queue |
| 7 | Static-only cache + generic offline page | browser: Cache Storage holds no roster HTML | keep old cache name bump to invalidate |
| 8 | Dedupe + conflict signal (`updated_at`) | pytest: replay and conflict scenarios | server flag: last-write-wins |
| 9 | Shared-device cleanup on logout | pytest/JS check: storage and caches empty after logout | never optional |
| 10 | Global kill switch documented and wired | pytest: flag off → no `/sw.js`, no registration | the switch itself |

**Turning it all off after something breaks**

1. Set the config flag to off, restart the app: `/sw.js` returns 404 and pages stop registering
   it (new visits).
2. In a browser console on an affected device, unregister and clear caches:
   `navigator.serviceWorker.getRegistrations().then(rs => rs.forEach(r => r.unregister()))` and
   `caches.keys().then(ks => ks.forEach(k => caches.delete(k)))`.
3. Any queued items remain in `AttendanceDB`; export them from the pending list (or a tiny
   console snippet) before clearing, so no attendance is lost.
4. The server side needs no rollback: `/api/save` is unchanged and remains the single write
   path.

---

## Out of scope (deliberately)

- Push notifications: the worker has a `push`/`notificationclick` stub that points at images
  that do not exist yet; not part of attendance sync.
- Any change to authentication, CSRF handling, or the Content-Security-Policy.
- Replacing `localStorage` drafts; they stay as a crash-safety copy next to the queue.
