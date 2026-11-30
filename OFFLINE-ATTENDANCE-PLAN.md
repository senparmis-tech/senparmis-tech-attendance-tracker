# Offline Attendance — Implementation Plan

**Status:** steps 1–2 are implemented. This revision plans true offline use: taking attendance
with no internet at all, including opening the app from closed. **Plan only — this document
changes no code.**

Scope: a teacher or Section Monitor prepares one of their own sections while online, then marks
attendance with no connection, closes the app, reopens it offline, and syncs later through the
normal sign-in and token checks.

---

## 1. What is already done

- `GET /sw.js` serves `static/js/sw.js` from the site root, publicly, with
  `Service-Worker-Allowed: /` and no-cache headers. `ATTENDANCE_OFFLINE=0` makes it a 404.
- `base.html` holds the only registration (at `/sw.js`, scope `/`). With the switch off it
  unregisters every worker and deletes every cache.
- `sw.js` caches **public static files only**, network-first, with the cache used only when the
  network fails. Page HTML and `/api/` responses are never cached or intercepted. Old caches are
  deleted on activate.
- Nothing is queued or synced; `/api/save` remains the only write path.

**The gap:** because no page is cached and navigation requests are not intercepted, opening the
app offline currently fails at the browser level. There is also no device-side roster, so even a
working shell would have nothing to show.

---

## 2. Target behaviour (acceptance)

Given **one** section prepared while online, with no connection at all:

1. Opening the app (cold start, from the home-screen icon or a bookmark) shows the marking screen
   for that prepared section within a couple of seconds.
2. The screen lists only that section's students (names and, subject to verification, enrollment
   ids). No other section, no other subject, no contact details.
3. Marks can be entered, changed and cleared **for today and the previous 7 days**; they survive
   closing and reopening the app.
4. Once the prepared data is 7 days old it is **read-only**: no new marks, but existing unsynced
   marks are never deleted automatically.
5. Later, while online and signed in, one action sends the marks through the normal login and CSRF
   checks, reports anything that could not be applied (including skipped names), and keeps what it
   could not apply.
6. Signing out warns with **Sync**, **Cancel** or **Discard** when marks are unsynced.
7. The prepare action and the offline screen both carry a "not for shared devices" notice.

---

## 3. What may sit on the device (and nothing else)

| Item | Why | Sensitivity |
|---|---|---|
| Account id | scopes and clears data; never shown | low |
| Subject + section names | needed to build the `/api/save` payload | low |
| Prepared date-time and expiry | shown to the user, drives read-only mode | low |
| Student **names** for that one section | marking by name | personal |
| **Enrollment ids** for that section | a **hint only** — used to detect a mismatch, never to choose the student; the name decides (decision 7) | personal, low |
| Marks entered (name/id → code) with the class date and a per-date version | the work being queued, and conflict detection | personal |
| Queue metadata (`clientId`, `queuedAt`, status) | duplicates and sync reporting | low |

Explicitly **not** stored: student numbers, guardian names/phones, email, address, notes, other
sections, server-rendered pages, session cookies, CSRF tokens, passwords. The existing
`/api/students` response is therefore *not* suitable for preparation — it includes guardian and
contact fields. Preparation needs its own whitelisted endpoint (§5).

There is **no passphrase or local encryption** (decision 10); protection is limited to names/ids
only, short lifetimes, clearing on sign-out and a visible clear action.

---

## 4. Public offline shell (the only page the worker may cache)

Add `GET /offline`: a public, static, data-free page (HTML + one JS file) added to
`PUBLIC_ENDPOINTS` (the second and last auth exception, alongside `service_worker`). It contains
no Jinja-rendered roster and no per-user content. Its JS reads IndexedDB and draws the marking UI.

Worker changes:

- Precache exactly `/offline`, `/static/js/offline.js` and the existing static assets. Every
  precache entry must return 200.
- Keep the current rule for static files (network-first, cache only on failure).
- Add one navigation rule: for `request.mode === 'navigate'`, try the network; **only if it
  fails**, respond with the cached `/offline`. The requested page itself is never cached — this is
  a fallback to a public shell, not a cached copy of a roster page.
- `/api/` and all other requests remain untouched.

**Test:** signed-out `GET /offline` is 200 and its HTML contains no student data; the worker
harness shows (a) a failed navigation returns the shell, (b) a successful navigation is not
intercepted, (c) `/api/*` is never handled, (d) every precache URL is 200.

**Off switch:** `OFFLINE_SHELL=0` → `/offline` 404 and the path is removed from the precache, so
the next activation drops it.

---

## 5. "Prepare for offline" (sections you can already mark)

- A **Prepare for offline** button on the attendance (marking) page, visible to teachers, Section
  Monitors and admins — but only for sections they can already mark. That reuses the existing
  scoping: a teacher only their own subject, a monitor only their assigned section, an admin any
  section. A subject with no owner can be prepared by an admin only. It is disabled offline
  (decisions 1 and 8).
- One prepared section at a time: preparing a different section replaces the previous record on
  that device, with a confirmation (decision 6).
- New endpoint `GET /api/offline_roster?subject=…&section=…`:
  - goes through the existing section scoping (`_section_of`), so the rules above apply without a
    second permission model;
  - returns exactly `{subject, section, students: [{name, enrollment_id}]}` — a whitelist, never
    the `/api/students` rows (decision 7);
  - is read-only; it never writes attendance.
- The page writes one prepared record to IndexedDB: account id, subject, section, the student
  list, `preparedAt`, `expiresAt` (7 days). Preparing again replaces the old record.
- The UI shows "Prepared for offline · N students · expires in X", a remove action, and the
  "not for shared devices" notice.

**Test:** with a temporary database — a teacher gets their own section; another teacher's subject
is refused; a monitor gets only their section; an admin can prepare an unowned subject and a
teacher cannot; the JSON has no guardian/contact/number keys; a second prepare replaces the first.

**Off switch:** `OFFLINE_PREPARE=0` → endpoint 404, button hidden, existing prepared records
remain readable but cannot be refreshed.

---

## 6. Marking with no connection

- `/offline` shows the one prepared section (with expiry). Choosing it shows the student list and a
  date picker limited to **today and the previous 7 days** — no future dates, nothing older
  (decision 6).
- The same code set as the normal page (present / absent / late / excused / recited), plus topic.
- Marks are written to IndexedDB immediately, per `(account, subject, section, class date)`, with
  `updatedAt` and the version the teacher started from (for the conflict check in §10). No network
  call is made on save.
- The screen shows "N marks waiting to sync" and a "Sync now" button that is disabled offline.
- **After 7 days the prepared data is read-only:** existing marks can still be viewed, exported or
  synced, but no new marks and no edits. Unsynced marks are never deleted automatically — only the
  teacher can discard them.

**Test:** browser check — mark a row, close the tab, reopen offline, the mark is still there; clear
a mark and it stays cleared; the date picker refuses a date outside the window; a record past its
expiry refuses new marks; no request appears in the Network panel.

**Off switch:** `OFFLINE_MARKING=0` → the shell shows prepared data read-only.

---

## 7. Syncing (foreground only)

- Sync runs from a normal page or the shell **while it is open and online**. No background sync
  is used (and none exists on iOS).
- Each queued item is POSTed to `/api/save` with the JSON body it already expects (`subject`,
  `section`, `date`, `topic`, `marks`) plus `clientId`/`queuedAt`, and the CSRF token taken from
  the live page's meta tag at that moment.
- Outcomes: **ok** → delete the item; **400** → keep it, mark "rejected" and show the server's
  validation message; **401/403** → stop, mark every remaining item "needs sign-in", keep them all,
  and send the user to sign in (then return to `/offline` and resume).
- A row is applied **only when its name exactly matches a student currently enrolled in that same
  subject and section**. The id is never used to choose a student: a name/id disagreement, a
  rename, or a removal puts the row in **needs review** and it is shown to the teacher.
- `/api/save` will also return the list of **skipped names** (decision 4). Any item that comes back
  with skipped names is kept as **needs review**, with those names shown; the applied rows are not
  re-sent.
- Flush oldest-first. One item per `(subject, section, date)`.
- Show a per-item report: saved / skipped names / rejected.

**Test:** temporary database; expired session keeps every item and changes nothing; after a fresh
sign-in the same items apply and disappear; a malformed item is rejected without blocking the
others; queued items contain no token or password.

**Off switch:** `OFFLINE_QUEUE=0` → marking still works locally but Sync is hidden, and the shell
offers Export/Clear instead.

---

## 8. Login expiry and CSRF at sync time

Facts today: the session lasts 12 hours, the token lives in the page meta tag and is replaced on
each sign-in, and only a live page can supply it.

- Queue items never carry a token. The token is read at flush time.
- If the session has expired, the flush stops at the first 401/403 and keeps everything; the user
  signs in normally (no credentials stored by the app), then resumes.
- No retry loop while signed out; resume only on a new sign-in or an explicit tap.

**Test:** clear the session cookie, attempt a sync, assert zero writes and the queue intact; sign
in again and assert the queue drains.

**Off switch:** covered by `OFFLINE_QUEUE=0`; the queue can always be exported or cleared by the
user.

---

## 9. Roster changes between prepare and sync (Option A)

**Chosen rule (decision 7): the name is the identity; the enrollment id is only a hint.** A mark
may be applied only when its **name exactly matches a student currently enrolled in that same
subject and section**. It is **never** matched by id alone.

- The prepared record stores both name and id (decision 7), but the id is used only to *detect*
  trouble — never to choose the student.
- If the name and id disagree, or the student was **renamed**, **removed** or **re-added**, the
  mark is kept as **needs review** and shown to the teacher. It is never applied and never dropped
  silently.
- If the name matches, the mark is applied; the id is irrelevant to that decision.
- `/api/save` returns the skipped names (decision 4), which populates the needs-review list.
- Students added since preparation cannot be marked offline; the report lists them as "added since
  preparation".
- Never auto-create students from an offline queue item.

### Step 3 result: enrollment ids are not stable

Tested on a temporary database (no schema or code change):

| Operation | Enrollment id | What the rule does |
|---|---|---|
| Rename a student | **kept** | old name no longer matches → **needs review** |
| Remove, then re-add (not the newest row) | **changed** (new id) | name matches again → applied to the re-added student |
| Delete the newest student, add a different student | **reused** by the different student | names differ → **needs review**, not applied |
| Delete and re-add a section | **reused** | same name in the same section → applied |
| Delete and re-add a subject | **reused** for new students | names differ → **needs review** |
| Backup restore, then a new enrolment | **reused** (ids discarded by the restore) | mismatch → **needs review** |
| Excel re-import after a delete | **reused** | same names → applied |
| `students.id` | **also reused** | irrelevant: never used for matching |

The cause is `id INTEGER PRIMARY KEY` without `AUTOINCREMENT`; deleting the highest row frees its
number for the next insert. Under the chosen rule this cannot mis-mark anyone: names are unique
globally, and the server already requires the row id and name to agree before trusting the id.

**Required tests for this step** (in `tests/test_enrollment_id_stability.py`, temp database):
id reuse after deleting the newest student, rename, remove and re-add, section re-creation,
subject delete and re-add, backup restore, Excel re-import, student-id reuse, and a stale-id test
showing a reused id with a different name does **not** mark the new student. Three
`xfail(strict=True)` tests record the unsafe behaviour; if ids ever stop being reused they will
XPASS and force this section to be updated.

**Test to add with the sync work:** a renamed student, a removed student and an id/name disagreement
each leave the mark in "needs review" and show it to the teacher; a matching name applies even when
the id changed.

**Off switch:** part of `OFFLINE_QUEUE=0`.

---

## 10. Duplicates and conflicts

- **Duplicates:** the queue is deduplicated by `(subject, section, date)` keeping the newest; the
  server upserts per student/date, so replaying an item cannot create a second row. An item is
  deleted only after an ok.
- **Conflicts (decision 5):** each class date gets a **version** (a counter or `updated_at` on the
  session row, bumped on every save). A queued item records the version it was based on. At sync:
  - same version → apply normally;
  - server version newer → **ask before overwriting**, showing that the date was changed on another
    device; the teacher chooses Overwrite or Cancel, and nothing is written until they choose.
- This is the one place the plan changes the data model: a version on the session/date, the save
  path bumping it, and the save/query path reading it.

**Test:** replaying the same item twice leaves one attendance row and one log entry; a stale item
is not written when the server's version is newer and the prompt is declined; choosing Overwrite
does write and bumps the version.

**Off switch:** if version-based conflicts are added, a server flag can fall back to
last-write-wins without changing the queue format.

---

**Off switch:** `OFFLINE_QUEUE=0` disables sync and the conflict prompt together; a server flag
(`OFFLINE_CONFLICT=last-write-wins`) can skip the prompt while still storing the version.

---

## 11. Logout, expiry, shared devices

- **Logout (decision 3)** — signing out with unsynced marks shows three choices: **Sync**, **Cancel**
  or **Discard**.
  - Sync flushes first (requires a connection and a live session); if it fails, the choice is shown
    again and nothing is deleted.
  - Cancel returns to the app with everything intact.
  - Discard deletes this account's prepared roster and queued marks, explicitly and only after the
    warning.
- **Expiry (decision 2)** — prepared data is valid for **7 days**. After that it is **read-only**: no
  new marks and no edits, but existing unsynced marks are **never auto-deleted**. They remain until
  the teacher syncs them or explicitly discards them; the UI shows the age and expiry.
- **Shared devices** — the prepare action and the offline screen show a **"not for shared devices"**
  notice (decision 11). A visible "Clear offline data on this device" action exists regardless of
  account state.
- The service worker cache holds only public static files and the empty shell; it never holds a
  roster page.

**Test:** all three logout choices behave as above (Sync failure keeps data; Cancel keeps data;
Discard removes only after confirmation); a record older than 7 days refuses new marks while its
unsynced marks survive; after Discard, IndexedDB has no prepared roster or marks for that account and
Cache Storage contains only public shell/static files.

**Off switch:** the clearing prompt is not optional and has no flag.

---

## 12. iPhone limits

- **No Background Sync.** Safari does not provide it, so syncing only happens in a foreground tab.
  There is no "sync in the background after you close the app" promise on iPhone.
- **Storage can be evicted.** Safari may clear website storage (including IndexedDB) under
  pressure or after a period of non-use. Unsynced marks can disappear. Mitigations: warn, show the
  unsynced count prominently, encourage syncing as soon as a connection exists, and offer an export
  of the queue as a rescue copy.
- **Add to Home Screen (decision 9)** is suggested, never required: the app warns about eviction
  and foreground-only sync, and offline marking stays available either way.
- The same foreground-only design also covers browsers that block Background Sync elsewhere.

**Test:** manual checklist in Safari (below); no automated test can force eviction.

---

## 13. What someone holding the unlocked phone could see

- The offline shell is public, but it renders only what is in IndexedDB: one prepared section's
  student **names and enrollment ids**, the section/subject, the dates marked, the codes entered and
  the prepare time.
- It does **not** contain student numbers, guardians, phones, emails, addresses, other sections or
  other teachers' data. Server pages are not in the cache.
- Anyone with the unlocked phone can open the shell; anyone who also opens browser developer tools
  can read the same IndexedDB records. The app cannot lock a phone it does not control.
- This exposure is **accepted (decision 11)**. The safeguards are: names/ids only, 7-day lifetime,
  clearing on sign-out (with the Sync/Cancel/Discard prompt), a visible clear action, no cached
  pages, and a **"not for shared devices"** notice on the prepare action and the offline screen.
- There is **no passphrase or local encryption (decision 10)**; the notice is the control.

---

## 14. Small steps (each with a test and an off switch)

Steps 1–2 are done. New work, adjusted to the recorded decisions:

| # | Step | Test | Off switch |
|---|---|---|---|
| 1 | Serve `/sw.js` with `Service-Worker-Allowed: /` | **done** — 200, JS type, header | `OFFLINE_ENABLED=0` |
| 2 | One registration, static-only network-first cache | **done** — harness: pages/API never cached | `OFFLINE_ENABLED=0` |
| 3 | **Prerequisite (done):** verify enrollment-id stability (rename, remove/re-add, newest delete, section/subject re-create, backup restore, Excel re-import) and adopt the matching rule | **done** — `tests/test_enrollment_id_stability.py`: ids are reused in several cases; 9 pass, 3 strict xfail record the unsafe property | none — behaviour only |
| 4 | Public `/offline` shell: no data, "not for shared devices" notice | signed-out 200; HTML has no student data; notice present | `OFFLINE_SHELL=0` |
| 5 | Worker caches shell + offline JS; failed-navigation fallback | harness: failed navigation → shell; successful navigation untouched; `/api` never | remove shell from precache |
| 6 | Scoped names+ids `/api/offline_roster` (teacher own, monitor own, admin any incl. unowned) | pytest scoping matrix; whitelist keys; no guardian/contact fields | `OFFLINE_PREPARE=0` |
| 7 | Prepare button on the attendance page; one section; replaces previous | endpoint test + browser/JS storage test; second prepare replaces | hide button |
| 8 | Offline marking for today + previous 7 days; read-only once expired | browser: reload offline, date window enforced, expired refuses new marks and keeps old ones | `OFFLINE_MARKING=0` |
| 9 | Foreground sync with login + CSRF | pytest: 401/403 keeps every item; ok removes | `OFFLINE_QUEUE=0` |
| 10 | `/api/save` returns skipped names; client keeps them as needs review (name match decides; id never used alone) | pytest: renamed, removed, added, and id/name-disagreement cases | `OFFLINE_QUEUE=0` |
| 11 | Per-date version; ask before overwrite | pytest: stale item prompts, nothing written until Overwrite, Cancel keeps the item | `OFFLINE_CONFLICT=last-write-wins` |
| 12 | Logout prompt: Sync / Cancel / Discard | pytest/JS: all three paths; data intact except Discard | not optional |
| 13 | 7-day expiry: roster read-only, unsynced marks never auto-deleted | time-shifted test; marks survive expiry | config duration |
| 14 | iPhone warning, unsynced badge, export rescue, shared-device notice | manual Safari checklist + export format test | hide export |
| 15 | Schema/API changes for steps 10–11 land as migrations with tested upgrade from an existing database | pytest: migrate an old DB, then sync | the flags above |
| 16 | Document and wire all switches | flag off → 404 / hidden / no cache | the switches |

**Turning it all off**

1. **First** make sure no device still holds unsynced marks: sync, or use Discard, on each device.
   Once `/offline` is gone there is no UI to reach those records.
2. `ATTENDANCE_OFFLINE=0` and restart: `/sw.js` 404, pages unregister the worker and clear caches
   (already implemented). Note the off-switch path clears caches but **not** IndexedDB.
3. On a device, the manual fallback remains: unregister via
   `navigator.serviceWorker.getRegistrations().then(rs => rs.forEach(r => r.unregister()))` and
   `caches.keys().then(ks => ks.forEach(k => caches.delete(k)))`.
4. The server needs no rollback: `/api/save` stays the only write path.

---

## 15. Decisions (recorded)

All eleven are settled; the earlier open questions are closed.

| # | Decision | Where it applies |
|---|---|---|
| 1 | Teachers, Section Monitors and admins may prepare — **only for sections they can already mark**; unowned subjects are admin-only. | §5 (scoping reuses `_section_of`, no second permission model) |
| 2 | Prepared data lasts **7 days**; after expiry **no new marks**, and unsynced marks are **never auto-deleted**. | §6, §11, §14/13 |
| 3 | Signing out with unsynced marks: **warn with Sync / Cancel / Discard**. | §11, §14/12 |
| 4 | Roster changes: **report and keep skipped names**; `/api/save` returns them. | §9, §7, §14/10 |
| 5 | **Per-date version**; **ask before overwrite**. | §10, §14/11 |
| 6 | **One section** at a time; dates **today and the past 7 days**. | §5, §6, §14/7–8 |
| 7 | **Option A — names are the identity, ids are advisory.** Store both; sync a mark only when the name exactly matches a student currently enrolled in the same subject and section; never match by id alone; rename/removal/id disagreement → needs review, shown to the teacher. Step 3 verified ids are reused (deletes, restores, re-imports). | §3, §5, §9, §14/3 |
| 8 | Prepare button on the **attendance page**; `/offline` is **public with no data**. | §4, §5, §14/4 |
| 9 | iPhone: **warn**, do not require Add to Home Screen. | §12, §14/14 |
| 10 | **No passphrase**; the local store is not encrypted by the app. | §3, §13 |
| 11 | Exposure **accepted**, with a **"not for shared devices" notice**. | §11, §13, §14/4, §14/14 |

**Consequences outside the offline feature (two small ones):**

- `/api/save` gains a `skipped` list in its response (decision 4).
- A per-date version is stored and compared (decision 5) — the only schema change in this plan.
- No schema change is made for enrollment ids: decision 7 chose Option A (names are the identity).

Both stay inside the existing save path; no new write endpoint is introduced.

---

## 16. Out of scope

- Background sync on iPhone (not available) and push notifications.
- Marking students who were not in the prepared roster; adding new students offline.
- Making enrollment ids stable (AUTOINCREMENT, UUID token columns, etc.) — decision 7 chose
  Option A, so ids stay advisory and get no schema change.
- Local passphrase/PIN or encryption at rest (decision 10).
- Any change to authentication, CSRF or CSP beyond the two public endpoints (`service_worker`,
  already done, and `/offline`). No other auth change is planned.
- Changing the existing static caching rule beyond adding the cached public shell.
- Replacing the current `localStorage` drafts in `mark.js`; they are separate from this offline
  store and are not used by the shell.
