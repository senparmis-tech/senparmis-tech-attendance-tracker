"""
CSRF and CSP tests.

Nothing here changes the application: these tests only describe behaviour that already has to
hold, so any failure is a real defect to report (not something this file works around).

Coverage rules
  * Every route that can change state (POST / PUT / PATCH / DELETE) must appear in one of two
    registries below. A newly added state-changing route makes
    `test_every_state_changing_route_is_covered` fail until it is registered - that is the
    "new routes fail the test" guard.
  * For every token-protected route: a missing token and a wrong token must both be rejected
    with the CSRF error (web form field / API header), and no data may change. A correct token
    must pass the CSRF check.
  * CSRF-exempt routes (login, api_login, setup) are listed with the protection that replaces
    the token, and that protection is exercised.

ATTENDANCE_DATA_DIR is redirected to a fresh temporary folder BEFORE flask_app is imported, and
the AI provider call is mocked, so no real database or network is touched.
"""
import hashlib
import os
import re
import sqlite3
import sys
import tempfile

_tmp = tempfile.mkdtemp(prefix="attendance_csrf_csp_test_")
os.environ["ATTENDANCE_DATA_DIR"] = _tmp

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

import pytest  # noqa: E402

import auth  # noqa: E402
import flask_app  # noqa: E402
import routes  # noqa: E402
import store  # noqa: E402
from config import BACKUP_DIR, DB_FILE  # noqa: E402

app = flask_app.app

PROJECT_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TEMPLATES = os.path.join(PROJECT_ROOT, "templates")
STATIC_JS = os.path.join(PROJECT_ROOT, "static", "js")

ADMIN_USER, ADMIN_PW = "csrf_admin", "csrfpass12345"

CSRF_ERROR = "Invalid CSRF token"

# ---------------------------------------------------------------------------
# Registry 1: routes that must reject missing/wrong tokens.
# ---------------------------------------------------------------------------
CSRF_REQUIRED = frozenset({
    "api_date_delete", "api_grade_item_add", "api_grade_item_delete", "api_grade_lock",
    "api_grade_rollcall_log", "api_grade_score", "api_grade_weights", "api_logout",
    "api_meet_alias", "api_open", "api_period_edit", "api_period_lock", "api_period_unlock",
    "api_save", "api_scan", "api_section_add", "api_section_delete", "api_section_rename",
    "api_set_key", "api_student_profile", "api_students_add", "api_students_remove",
    "api_subject_add", "api_subject_archive", "api_subject_delete", "api_subject_unarchive",
    "api_teacher_add", "api_teacher_assign", "api_teacher_delete", "api_teacher_password",
    "backups_reimport_excel", "backups_restore", "dates_delete", "grades_item_add",
    "grades_item_delete", "grades_lock", "grades_scores", "grades_weights", "import_meet",
    "periods_edit", "periods_lock", "periods_unlock", "preview_monitor", "sections_add",
    "sections_delete", "sections_rename", "students_add", "students_profile", "students_remove",
    "subjects_add", "subjects_archive", "subjects_delete", "subjects_delete_image",
    "subjects_rename", "subjects_unarchive", "subjects_upload_image", "teachers_add", "logout",
    "teachers_assign_subject", "teachers_delete", "teachers_password",
})

# ---------------------------------------------------------------------------
# Registry 2: state-changing routes deliberately exempt from CSRF, and what
# protects them instead of a token.
# ---------------------------------------------------------------------------
CSRF_EXEMPT = {
    "login": "Per-client-IP rate limit (5 failures then a 5 minute lock), same-origin POST check, "
             "and the password is verified against a stored hash; only a session is created.",
    "api_login": "Same per-client-IP rate limit and same-origin POST check; a session is only "
                 "created when the supplied password matches a stored hash.",
    "setup": "Only reachable from localhost and only while no teacher account exists, so it "
             "cannot be used to change an established installation.",
}


# ------------------------------------------------------------------ fixtures
@pytest.fixture(scope="module", autouse=True)
def _accounts():
    store.ensure_db()
    if not any(t["username"] == ADMIN_USER for t in store.list_teachers()):
        store.create_teacher(ADMIN_USER, "CSRF Admin", ADMIN_PW, is_admin=True)
    yield


@pytest.fixture(autouse=True)
def _mock_ai(monkeypatch):
    """Never call the real AI provider from a test."""
    monkeypatch.setattr(routes, "call_ai", lambda *args, **kwargs: {"marks": []})


def _web_client():
    c = app.test_client()
    auth._fails.clear()
    r = c.post("/login", data={"username": ADMIN_USER, "password": ADMIN_PW})
    assert r.status_code == 302, "web login failed"
    return c


def _api_client():
    c = app.test_client()
    auth._fails.clear()
    r = c.post("/api/login", json={"username": ADMIN_USER, "password": ADMIN_PW})
    assert r.status_code == 200, "API login failed"
    return c


def _token(c):
    with c.session_transaction() as sess:
        return sess.get("_csrf_token", "")


def _state_changing_routes():
    out = {}
    for rule in app.url_map.iter_rules():
        methods = rule.methods - {"HEAD", "OPTIONS"}
        if methods & {"POST", "PUT", "PATCH", "DELETE"}:
            out[rule.endpoint] = {"rule": rule.rule, "methods": sorted(methods)}
    return out


def _fingerprint():
    """Cheap digest of every table's row count plus the backup folder listing."""
    parts = []
    conn = sqlite3.connect(DB_FILE)
    try:
        names = [r[0] for r in conn.execute(
            "SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name")]
        for name in names:
            try:
                count = conn.execute(f'SELECT COUNT(*) FROM "{name}"').fetchone()[0]
            except sqlite3.Error:
                count = -1
            parts.append((name, count))
    finally:
        conn.close()
    backups = tuple(sorted(os.listdir(BACKUP_DIR))) if os.path.isdir(BACKUP_DIR) else ()
    parts.append(("__backups__", backups))
    return hashlib.sha256(repr(parts).encode()).hexdigest()


def _post(c, path, token, surface):
    """POST with a missing (None), wrong or correct token."""
    if surface == "web":
        data = {} if token is None else {"_csrf_token": token}
        return c.post(path, data=data)
    headers = {} if token is None else {"X-CSRF-Token": token}
    return c.post(path, json={}, headers=headers)


def _is_csrf_rejection(response):
    return response.status_code == 403 and CSRF_ERROR in response.get_data(as_text=True)


# ------------------------------------------------------- registry completeness
def test_every_state_changing_route_is_covered():
    discovered = set(_state_changing_routes())
    registered = set(CSRF_REQUIRED) | set(CSRF_EXEMPT)
    missing = discovered - registered
    stale = registered - discovered
    assert not missing, (
        "New state-changing route(s) are not covered by these CSRF tests: "
        f"{sorted(missing)}. Add each one to CSRF_REQUIRED (and it is tested automatically) "
        "or to CSRF_EXEMPT with the protection that replaces the token."
    )
    assert not stale, f"Registered routes that no longer exist: {sorted(stale)}"


def test_exempt_routes_are_exactly_the_public_ones():
    discovered = set(_state_changing_routes())
    exempt_discovered = {ep for ep in discovered if ep in auth.PUBLIC_ENDPOINTS}
    assert exempt_discovered == set(CSRF_EXEMPT), (
        f"CSRF exemptions moved: discovered {sorted(exempt_discovered)}, "
        f"documented {sorted(CSRF_EXEMPT)}"
    )
    assert not (set(CSRF_REQUIRED) & auth.PUBLIC_ENDPOINTS), "a CSRF-required route is public"


def test_each_exemption_documents_its_replacement_protection():
    for endpoint, reason in CSRF_EXEMPT.items():
        assert reason and len(reason) > 40, f"{endpoint} has no documented protection"


# ----------------------------------------------- missing / wrong / correct token
@pytest.mark.parametrize("endpoint", sorted(CSRF_REQUIRED))
def test_csrf_token_enforced_and_data_unchanged(endpoint):
    rule = _state_changing_routes()[endpoint]["rule"]
    failures = []

    for surface, make_client in (("web", _web_client), ("api", _api_client)):
        # Log in first: a successful login itself deletes a login_attempts row, which would
        # otherwise look like "data changed during a rejected request".
        client = make_client()
        before = _fingerprint()

        # 1. missing token -> rejected
        r = _post(client, rule, None, surface)
        if not _is_csrf_rejection(r):
            failures.append(f"{surface} missing token: got {r.status_code}, expected 403 CSRF error")

        # 2. wrong token -> rejected
        r = _post(client, rule, "definitely-not-the-token", surface)
        if not _is_csrf_rejection(r):
            failures.append(f"{surface} wrong token: got {r.status_code}, expected 403 CSRF error")

        # nothing changed while requests were being rejected
        if _fingerprint() != before:
            failures.append(f"{surface} rejected request changed stored data")

        # 3. correct token -> passes the CSRF check (may fail later for other reasons)
        r = _post(client, rule, _token(client), surface)
        if CSRF_ERROR in r.get_data(as_text=True):
            failures.append(f"{surface} correct token was rejected: {r.status_code}")

    assert not failures, f"{endpoint} ({rule}): " + "; ".join(failures)


# ------------------------------- protection that replaces the token on exemptions
def test_login_exemption_is_rate_limited():
    c = app.test_client()
    auth._fails.clear()
    peer = {"REMOTE_ADDR": "203.0.113.51"}
    for _ in range(5):
        c.post("/login", data={"username": ADMIN_USER, "password": "wrong-password"},
               environ_overrides=peer)
    locked = c.post("/login", data={"username": ADMIN_USER, "password": "wrong-password"},
                    environ_overrides=peer)
    auth._fails.clear()
    assert "Too many wrong passwords" in locked.get_data(as_text=True)


def test_api_login_exemption_is_rate_limited():
    c = app.test_client()
    auth._fails.clear()
    peer = {"REMOTE_ADDR": "203.0.113.52"}
    for _ in range(5):
        c.post("/api/login", json={"username": ADMIN_USER, "password": "wrong-password"},
               environ_overrides=peer)
    locked = c.post("/api/login", json={"username": ADMIN_USER, "password": "wrong-password"},
                    environ_overrides=peer)
    auth._fails.clear()
    assert locked.status_code == 429


def test_setup_exemption_closes_once_an_account_exists():
    c = app.test_client()
    r = c.get("/setup")
    assert r.status_code == 302 and "/login" in r.headers["Location"]


# ------------------------------------------------- every rendered POST form
def _plain_get_pages():
    pages = set()
    for rule in app.url_map.iter_rules():
        if "GET" in rule.methods and not rule.arguments and not rule.rule.startswith("/static"):
            if rule.rule in {"/logout", "/api/logout", "/setup"}:
                continue
            pages.add(rule.rule)
    return sorted(pages)


@pytest.mark.parametrize("path", _plain_get_pages())
def test_every_post_form_on_rendered_pages_has_a_token(path):
    c = _web_client()
    r = c.get(path)
    if r.status_code != 200 or "text/html" not in r.headers.get("Content-Type", ""):
        pytest.skip(f"{path} did not render an HTML page ({r.status_code})")

    html = r.get_data(as_text=True)
    problems = []
    for form in re.finditer(r"<form\b([^>]*)>(.*?)</form>", html, re.S | re.I):
        attrs, body = form.group(1), form.group(2)
        if not re.search(r'method\s*=\s*["\']?post', attrs, re.I):
            continue
        action = re.search(r'action\s*=\s*["\']([^"\']*)', attrs, re.I)
        where = action.group(1) if action else path
        token = re.search(r'name=["\']_csrf_token["\'][^>]*value=["\']([^"\']*)', body, re.I)
        if not token or not token.group(1).strip():
            problems.append(where)
    assert not problems, f"POST form(s) without a CSRF token on {path}: {problems}"


# ------------------------------------------------- JS POSTs must send the token
def _js_files():
    if not os.path.isdir(STATIC_JS):
        return []
    return [os.path.join(STATIC_JS, n) for n in sorted(os.listdir(STATIC_JS)) if n.endswith(".js")]


@pytest.mark.parametrize("template", sorted(n for n in os.listdir(TEMPLATES) if n.endswith(".html")))
def test_every_post_form_in_every_template_has_the_token(template):
    """Covers forms that only render in some branches (delete buttons, restore rows, ...).

    The rendered-page test below proves the token reaches real HTML; this one proves no
    template contains a POST form that would be emitted without one.
    """
    with open(os.path.join(TEMPLATES, template), encoding="utf-8") as fh:
        html = fh.read()
    problems = []
    for form in re.finditer(r"<form\b([^>]*)>(.*?)</form>", html, re.S | re.I):
        attrs, body = form.group(1), form.group(2)
        if not re.search(r'method\s*=\s*["\']?post', attrs, re.I):
            continue
        action = re.search(r'action\s*=\s*["\']([^"\']*)', attrs, re.I)
        label = action.group(1) if action else template
        if not re.search(r'name=["\']_csrf_token["\']', body, re.I):
            problems.append(label)
    assert not problems, f"POST form(s) without _csrf_token in {template}: {problems}"


@pytest.mark.parametrize("path", _js_files())
def test_every_js_post_sends_the_csrf_token(path):
    with open(path, encoding="utf-8") as fh:
        source = fh.read()
    posts = list(re.finditer(r"method\s*:\s*['\"]POST['\"]", source))
    if not posts:
        pytest.skip(f"{os.path.basename(path)} sends no POST")
    assert "X-CSRF-Token" in source or "eclaroCsrfHeaders" in source, (
        f"{os.path.basename(path)} issues POST requests without attaching a CSRF token"
    )
    # Each POST site itself (not just somewhere in the file) must carry the header.
    for match in posts:
        window = source[match.start():match.start() + 400]
        assert "X-CSRF-Token" in window or "eclaroCsrfHeaders" in window, (
            f"a POST in {os.path.basename(path)} does not attach the CSRF header"
        )


def test_service_worker_requests_and_sends_a_csrf_token():
    path = os.path.join(STATIC_JS, "sw.js")
    with open(path, encoding="utf-8") as fh:
        source = fh.read()
    assert "csrf-token-request" in source, "sw.js must ask the page for the current token"
    assert "requestCsrfToken" in source and "X-CSRF-Token" in source
    for match in re.finditer(r"method\s*:\s*['\"]POST['\"]", source):
        window = source[match.start():match.start() + 400]
        assert "X-CSRF-Token" in window, "a background POST in sw.js would send no CSRF token"


# ------------------------------------------------------------------------ CSP
CSP_EXPECTATIONS = [
    "default-src 'self'",
    "script-src 'self' 'unsafe-inline'",
    "style-src 'self' 'unsafe-inline' https://fonts.googleapis.com",
    "img-src 'self' data: blob:",
    "font-src 'self' https://fonts.gstatic.com",
    "connect-src 'self' https://fonts.googleapis.com https://fonts.gstatic.com",
    "object-src 'none'",
    "base-uri 'self'",
    "form-action 'self'",
]


def _assert_csp(response, where):
    assert "Content-Security-Policy" in response.headers, f"no CSP header on {where}"
    csp = response.headers["Content-Security-Policy"]
    for part in CSP_EXPECTATIONS:
        assert part in csp, f"{where}: CSP is missing {part!r}\n{csp}"
    assert "blob:" in re.search(r"img-src[^;]*", csp).group(0), f"{where}: images cannot use blob:"
    assert "https://fonts.googleapis.com" in re.search(r"style-src[^;]*", csp).group(0), (
        f"{where}: Google Fonts styles are not allowed")
    assert "https://fonts.gstatic.com" in re.search(r"font-src[^;]*", csp).group(0), (
        f"{where}: Google Fonts files are not allowed")


def test_csp_on_a_normal_page():
    _assert_csp(_web_client().get("/"), "GET /")


def test_csp_on_an_api_response():
    _assert_csp(_api_client().get("/api/me"), "GET /api/me")


def test_csp_on_an_error_page():
    r = _web_client().get("/definitely-not-a-page")
    assert r.status_code == 404
    _assert_csp(r, "404 page")


def test_csp_on_a_500_page(monkeypatch):
    def boom():
        raise RuntimeError("boom")

    monkeypatch.setitem(app.config, "PROPAGATE_EXCEPTIONS", False)
    monkeypatch.setitem(app.view_functions, "dashboard", boom)
    r = _web_client().get("/")
    assert r.status_code == 500
    _assert_csp(r, "500 page")
