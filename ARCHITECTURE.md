# Eclaro Academy — Architecture

## Main files

| File / folder | Responsibility |
|---|---|
| `flask_app.py` | Entrypoint: imports route modules, initializes SQLite, runs locally; PythonAnywhere imports `app` from here. |
| `web.py`, `config.py` | Flask app/session setup and runtime settings/data paths. |
| `auth.py` | Login/logout, session identity, request gate, CSRF and role checks. |
| `routes.py` | Browser pages and core JSON APIs: dashboard, attendance, records, import/scan, students, subjects, backups and exports. |
| `api_mobile.py` | Additional Android JSON endpoints for subject/section/student, grade, period and teacher management. |
| `store.py`, `db.py` | Data rules, teacher/section filtering, transactions, backups; SQLite connections and schema migrations. |
| `lookup.py`, `grade_roll.py`, `period_routes.py` | Student lookup, grade roll-call, term management routes. |
| `helpers.py`, `excel_io.py`, `excel_period.py`, `meet_import.py`, `ai_scan.py` | Shared validation/logging; Excel read/write; Meet CSV parsing; AI image-to-attendance parsing. |
| `set_password.py`, `migrate_excel.py` | Interactive account password changes and legacy Excel migration. |
| `templates/`, `static/` | Jinja pages/forms and browser CSS, JavaScript, images, manifest and service worker. |
| `android_app/`, `tests/` | Kotlin/Compose mobile client (Retrofit/OkHttp, Room drafts, session manager) and automated tests. |

## Request flow

```mermaid
flowchart TD
  B[Browser: templates + JavaScript] --> F[Flask app]
  M[Android: Compose + Retrofit / OkHttp] --> F
  F --> A[auth.py: session, role, Origin, CSRF gate]
  A --> R[Web routes or JSON API routes]
  R --> S[store.py: scoped data operations]
  S --> D[db.py: SQLite connection / migrations]
  D --> Q[(attendance.db)]
```

The browser submits forms or JavaScript requests; forms carry `_csrf_token` and JSON POSTs use `X-CSRF-Token` from the page meta tag. Android signs in at `/api/login`; OkHttp retains the Flask session cookie and `ReauthInterceptor` signs in again after a `401`. Both clients pass through `auth.py`. Route handlers call `store.py`, which applies data-scope rules and transaction/backup behavior; `db.py` reads/writes SQLite. Responses return as HTML or JSON. Excel, Meet CSV and AI scanning are supporting import/export paths.

## Roles

- **Administrator:** a teacher account with `is_admin=True` (session role remains `teacher`). Can see all subjects/sections and use admin-only teacher/account, subject assignment, backup/restore and management actions; can preview a monitor view.
- **Faculty teacher:** a teacher account without admin/monitor flags. `store.py` limits subject data to subjects assigned to that teacher; can manage assigned attendance, records, students, grades and terms as permitted by routes.
- **Section monitor:** a teacher account with `is_monitor` / `monitor_section_id`. Data is restricted to the assigned section and the auth gate applies a monitor endpoint allow-list; supports section roll call and permitted roster, records, scan, lookup and log workflows, not admin management.
- **Student:** uses the shared student access key; read-only access is limited to records and identity/logout endpoints.

## Secrets, data and backups

`config.py` uses `ATTENDANCE_DATA_DIR`, or the project folder if unset, as `DATA_DIR`. In it: `attendance.db` is the live SQLite database; `attendance_records.xlsx` is the legacy import source; `secret_key.txt` stores the Flask signing key if `ATTENDANCE_SECRET_KEY` is not set; optional AI keys use `ANTHROPIC_API_KEY`, `GEMINI_API_KEY` or `GOOGLE_API_KEY`, falling back to `api_key.txt`. Teacher and student credentials are stored as hashes in `teachers.password_hash` and `student_auth.hash`; `set_password.py` changes them. Runtime code does not read plaintext passwords from `passwords.txt`.

Backups go to `ATTENDANCE_BACKUP_DIR`, or `DATA_DIR/backups`, as timestamped SQLite `.db` snapshots and `attendance_LATEST.db`. `migrate_excel.py` can preserve a previous database as `attendance.db.bak`. Other local data includes `changes_log.jsonl`, `meet_aliases.json` and `subject_images/`. `.gitignore` excludes database, key, log, alias, backup and uploaded-image data.

**Observed mobile caveat:** `auth.py` requires `_csrf_token` or `X-CSRF-Token` on authenticated POSTs. The Android Retrofit/OkHttp source retains the session cookie but has no CSRF-token retrieval or header injection, so authenticated mobile writes may receive `403`. This is documented from the current code; no code was changed.
