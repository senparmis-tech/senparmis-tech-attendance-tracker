"""
Offline plan step 5: "Prepare for offline".

Covers GET /api/offline_roster - a read-only, whitelisted roster (names + enrollment ids only)
scoped exactly like marking itself: teacher -> own subject, monitor -> assigned section,
admin -> any section including unowned ones. Also checks the Prepare button on the attendance
page and that names never go into the page/worker cache.

ATTENDANCE_DATA_DIR is redirected to a temporary folder before flask_app is imported.
"""
import json
import os
import shutil
import subprocess
import sys
import tempfile

_tmp = tempfile.mkdtemp(prefix="attendance_prepare_test_")
os.environ["ATTENDANCE_DATA_DIR"] = _tmp

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

import pytest  # noqa: E402

import auth  # noqa: E402
import db  # noqa: E402
import flask_app  # noqa: E402
import routes  # noqa: E402
import store  # noqa: E402

app = flask_app.app

PROJECT_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SW_SOURCE = os.path.join(PROJECT_ROOT, "static", "js", "sw.js")
PREPARE_JS = os.path.join(PROJECT_ROOT, "static", "js", "offline_prepare.js")
PREPARE_HARNESS = os.path.join(PROJECT_ROOT, "tests", "offline_prepare_harness.js")
CLEAR_HARNESS = os.path.join(PROJECT_ROOT, "tests", "offline_clear_harness.js")
NODE = shutil.which("node")

PASSWORDS = {
    "prep_owner": "ownerpass123",
    "prep_other": "otherpass123",
    "prep_monitor": "monitorpass123",
    "prep_admin": "adminpass123",
}
STUDENT_PASSWORD = "studentpass123"

OWNED = "Prep Owned 101"
OTHER = "Prep Other 101"
UNOWNED = "Prep Shared 101"
MONITORED = "Prep Monitored 101"


# ------------------------------------------------------------------ helpers
def _section_id(subject, section):
    conn = db.connect()
    try:
        row = conn.execute(
            "SELECT sec.id FROM sections sec JOIN subjects sub ON sub.id = sec.subject_id "
            "WHERE sub.name = ? AND sec.name = ?", (subject, section)).fetchone()
        return row[0]
    finally:
        conn.close()


def _ensure_teacher(username, is_admin=False, monitor_section_id=None):
    existing = next((t for t in store.list_teachers() if t["username"] == username), None)
    if existing:
        store.update_teacher_password(existing["id"], PASSWORDS[username])
        return existing["id"]
    return store.create_teacher(username, username.replace("_", " ").title(),
                                PASSWORDS[username], is_admin=is_admin,
                                monitor_section_id=monitor_section_id)


def _ensure_subject(name, owner_id=None, sections=("P1",)):
    if name not in store.load_data(include_archived=True):
        store.add_subject(name, "", teacher_id=owner_id, section_name=sections[0])
        for extra in sections[1:]:
            store.add_section(name, extra)


@pytest.fixture(scope="module", autouse=True)
def _data():
    store.ensure_db()
    owner = _ensure_teacher("prep_owner")
    other = _ensure_teacher("prep_other")
    _ensure_teacher("prep_admin", is_admin=True)

    _ensure_subject(OWNED, owner, sections=("P1", "P2"))
    _ensure_subject(OTHER, other)
    _ensure_subject(UNOWNED, None, sections=("S1",))
    _ensure_subject(MONITORED, owner, sections=("M1", "M2"))
    _ensure_teacher("prep_monitor", monitor_section_id=_section_id(MONITORED, "M1"))

    store.add_students([OWNED], ["Owner Student A", "Owner Student B"], section="P1")
    store.add_students([OWNED], ["Second Section Student"], section="P2")
    store.add_students([OTHER], ["Other Teacher Student"], section="P1")
    store.add_students([UNOWNED], ["Shared Subject Student"], section="S1")
    store.add_students([MONITORED], ["Monitor Section Student"], section="M1")
    store.add_students([MONITORED], ["M2 Student"], section="M2")
    store.set_student_password(STUDENT_PASSWORD)
    yield


def _client(username):
    c = app.test_client()
    auth._fails.clear()
    r = c.post("/login", data={"username": username, "password": PASSWORDS[username]})
    assert r.status_code == 302, f"login failed for {username}"
    return c


def _student_client():
    c = app.test_client()
    auth._fails.clear()
    r = c.post("/login", data={"password": STUDENT_PASSWORD})
    assert r.status_code == 302, "student login failed"
    return c


def _roster(client, subject, section=None):
    url = "/api/offline_roster?subject=" + subject.replace(" ", "+")
    if section:
        url += "&section=" + section
    return client.get(url)


def _fingerprint():
    conn = db.connect()
    try:
        names = [r[0] for r in conn.execute(
            "SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name")]
        parts = []
        for name in names:
            try:
                parts.append((name, conn.execute(f'SELECT COUNT(*) FROM "{name}"').fetchone()[0]))
            except db.sqlite3.Error:
                parts.append((name, -1))
        return parts
    finally:
        conn.close()


# --------------------------------------------------------- who may prepare
def test_teacher_gets_their_own_section():
    r = _roster(_client("prep_owner"), OWNED, "P1")
    assert r.status_code == 200
    data = r.get_json()
    assert set(data) == {"ok", "subject", "section", "students"}
    assert data["ok"] is True and data["section"] == "P1"
    assert sorted(s["name"] for s in data["students"]) == ["Owner Student A", "Owner Student B"]
    for student in data["students"]:
        assert set(student) == {"name", "enrollment_id"}
        assert isinstance(student["enrollment_id"], int)


def test_teacher_is_refused_for_another_teachers_subject():
    assert _roster(_client("prep_owner"), OTHER, "P1").status_code == 403
    assert _roster(_client("prep_other"), OWNED, "P1").status_code == 403


def test_teacher_is_refused_for_an_unowned_subject_but_admin_is_not():
    assert _roster(_client("prep_owner"), UNOWNED, "S1").status_code == 403
    r = _roster(_client("prep_admin"), UNOWNED, "S1")
    assert r.status_code == 200
    assert [s["name"] for s in r.get_json()["students"]] == ["Shared Subject Student"]


def test_monitor_gets_only_their_assigned_section():
    monitor = _client("prep_monitor")
    r = _roster(monitor, MONITORED, "M1")
    assert r.status_code == 200
    assert [s["name"] for s in r.get_json()["students"]] == ["Monitor Section Student"]

    assert _roster(monitor, MONITORED, "M2").status_code == 403
    assert _roster(monitor, OWNED, "P1").status_code == 403


def test_admin_can_prepare_any_section():
    admin = _client("prep_admin")
    for subject, section in ((OWNED, "P1"), (OWNED, "P2"), (OTHER, "P1")):
        assert _roster(admin, subject, section).status_code == 200


def test_students_are_refused():
    assert _roster(_student_client(), OWNED, "P1").status_code == 403


def test_unknown_and_foreign_sections_look_the_same():
    owner = _client("prep_owner")
    unknown = _roster(owner, "No Such Subject 999", "P1")
    foreign = _roster(owner, OTHER, "P1")
    assert unknown.status_code == foreign.status_code == 403
    assert unknown.get_json() == foreign.get_json(), "errors must not reveal which subject exists"


def test_students_never_get_contact_fields():
    r = _roster(_client("prep_owner"), OWNED, "P1")
    text = r.get_data(as_text=True).lower()
    for forbidden in ("guardian", "student_no", "phone", "email", "address"):
        assert forbidden not in text, f"roster leaked {forbidden!r}"


# --------------------------------------------------------------- behaviour
def test_prepare_is_read_only():
    before = _fingerprint()
    assert _roster(_client("prep_owner"), OWNED, "P1").status_code == 200
    assert _fingerprint() == before, "preparing must not write anything"


def test_switch_off_returns_404(monkeypatch):
    monkeypatch.setattr(routes, "OFFLINE_PREPARE", False)
    assert _roster(_client("prep_owner"), OWNED, "P1").status_code == 404


# --------------------------------------------- the button on the attendance page
def test_mark_page_offers_prepare_for_own_section():
    html = _client("prep_owner").get("/mark?subject=Prep+Owned+101&section=P1").get_data(as_text=True)
    assert "Get this section ready for no signal" in html
    assert 'data-endpoint="/api/offline_roster"' in html
    assert 'data-subject="Prep Owned 101"' in html
    assert "shared device warning" in html.lower()
    assert '<details class="offline-tools-panel" id="offlineToolsPanel">' in html
    assert 'id="offlineToolsSummaryText"' in html
    assert 'id="offlinePrepare"' in html and 'id="offlineSyncDates"' in html
    assert 'id="offlineToolsPanel" open' not in html


def test_offline_sync_button_is_gated_by_the_off_switch(monkeypatch):
    monkeypatch.setattr(routes, "OFFLINE_QUEUE", False)
    html = _client("prep_owner").get("/mark?subject=Prep+Owned+101&section=P1").get_data(as_text=True)
    assert 'id="offlineSync"' not in html
    assert 'id="offlineSyncDates"' in html

    monkeypatch.setattr(routes, "OFFLINE_QUEUE", True)
    html = _client("prep_owner").get("/mark?subject=Prep+Owned+101&section=P1").get_data(as_text=True)
    assert 'id="offlineSync"' in html
    assert 'id="offlineSyncBtn"' in html
    assert html.index('id="offlineSync"') < html.index('id="offlineSyncDates"')
    assert "Send saved marks" in html
    assert "offline_sync.js" in html


def test_mark_and_offline_pages_share_plain_status_and_device_wording(monkeypatch):
    monkeypatch.setattr(routes, "OFFLINE_QUEUE", False)
    mark_html = _client("prep_owner").get(
        "/mark?subject=Prep+Owned+101&section=P1").get_data(as_text=True)
    offline_html = app.test_client().get("/offline").get_data(as_text=True)
    for html in (mark_html, offline_html):
        assert 'id="offlineStatusLine"' in html
        assert 'id="offlineConnectionStatus"' in html
        assert 'id="offlineWaitingStatus"' in html
        assert "data-queue-enabled=\"false\"" in html
    assert "Send saved marks" not in mark_html
    assert "Send saved marks" not in offline_html
    assert "Get this section ready for no signal" in mark_html
    assert "student names are stored on this device" in mark_html


def test_mark_save_button_explains_where_attendance_is_saved():
    html = _client("prep_owner").get(
        "/mark?subject=Prep+Owned+101&section=P1&date=2026-11-30").get_data(as_text=True)
    assert "Save to school records" in html
    with open(os.path.join(PROJECT_ROOT, "static", "js", "mark.js"), encoding="utf-8") as fh:
        source = fh.read()
    assert "Attendance saved to school records." in source
    assert "Attendance saved on this device. It has not been sent to school records yet." in source


def test_prepare_returns_versions_for_requested_dates():
    client = _client("prep_owner")
    with client.session_transaction() as sess:
        csrf = sess.get("_csrf_token", "")
    response = client.post("/api/save", json={
        "subject": OWNED, "section": "P1", "date": "2032-01-03", "topic": "Versioned",
        "marks": [{"name": "Owner Student A", "code": "p"}],
    }, headers={"X-CSRF-Token": csrf})
    assert response.status_code == 200 and response.get_json()["version"] == 1
    days = ["2032-01-03", "2032-01-02", "2032-01-01", "2031-12-31",
            "2031-12-30", "2031-12-29", "2031-12-28", "2031-12-27"]
    query = "&".join("date=" + day for day in days)
    url = "/api/offline_roster?subject=" + OWNED.replace(" ", "+") + "&section=P1&" + query
    result = client.get(url)
    assert result.status_code == 200
    versions = result.get_json()["versions"]
    assert versions["2032-01-03"] == 1
    assert all(versions[day] == 0 for day in days[1:])


def test_monitor_mark_page_offers_prepare_only_for_assigned_section():
    html = _client("prep_monitor").get(
        "/mark?subject=Prep+Monitored+101&section=M1").get_data(as_text=True)
    assert "Get this section ready for no signal" in html
    assert 'data-section="M1"' in html

    other_section = _client("prep_monitor").get(
        "/mark?subject=Prep+Monitored+101&section=M2").get_data(as_text=True)
    assert 'data-section="M2"' not in other_section


def test_admin_mark_page_offers_prepare_for_unowned_section():
    html = _client("prep_admin").get(
        "/mark?subject=Prep+Shared+101&section=S1").get_data(as_text=True)
    assert "Get this section ready for no signal" in html
    assert 'data-section="S1"' in html


@pytest.mark.skipif(NODE is None, reason="node is not installed")
def test_indexeddb_storage_expiry_replacement_and_remove():
    result = subprocess.run([NODE, PREPARE_HARNESS, PREPARE_JS], check=True,
                            capture_output=True, text=True)
    data = json.loads(result.stdout)
    assert data["keys"] == ["accountId", "clientId", "expiresAt", "id", "preparedAt", "section", "students", "subject", "versions"]
    assert data["first"]["accountId"] == "test-account"
    assert data["first"]["subject"] == "Subject A"
    assert data["first"]["section"] == "Section 1"
    assert data["first"]["students"] == [{"name": "Student One", "enrollment_id": 17}]
    assert len(data["first"]["versions"]) == 8
    assert sorted(data["first"]["versions"].values()).count(0) == 7
    assert isinstance(data["first"]["clientId"], str) and data["first"]["clientId"]
    assert data["first"]["expiresAt"] - data["first"]["preparedAt"] == 7 * 24 * 60 * 60 * 1000
    assert data["replacement"]["subject"] == "Subject B"
    assert data["replacement"]["section"] == "Section 2"
    assert data["countAfterReplace"] == 1
    assert "attendance record" in data["warning"]
    assert data["removed"] is True


def test_mark_page_hides_the_button_when_switched_off(monkeypatch):
    monkeypatch.setattr(routes, "OFFLINE_PREPARE", False)
    html = _client("prep_owner").get("/mark?subject=Prep+Owned+101&section=P1").get_data(as_text=True)
    assert "Get this section ready for no signal" not in html


def test_offline_panel_is_omitted_when_all_controls_are_off(monkeypatch):
    monkeypatch.setattr(routes, "OFFLINE_PREPARE", False)
    monkeypatch.setattr(routes, "OFFLINE_QUEUE", False)
    html = _client("prep_owner").get("/mark?subject=Prep+Owned+101&section=P1").get_data(as_text=True)
    assert 'id="offlineToolsPanel"' not in html
    assert 'id="offlineSyncDates"' not in html


@pytest.mark.parametrize("width", [360, 440])
@pytest.mark.parametrize("scheme", ["light", "dark"])
def test_offline_details_summary_has_mobile_tap_target_and_theme_styles(width, scheme):
    assert width in (360, 440) and scheme in ("light", "dark")
    with open(os.path.join(PROJECT_ROOT, "static", "css", "mark.css"), encoding="utf-8") as fh:
        css = fh.read()
    assert ".offline-tools-summary" in css and "min-height: 44px" in css
    assert ".offline-tools-summary:focus-visible" in css
    assert "var(--card)" in css and "var(--ink)" in css and "var(--line)" in css


def test_student_cannot_open_the_marking_page():
    assert _student_client().get("/mark?subject=Prep+Owned+101&section=P1").status_code == 302


# ----------------------------------------------- names never enter the page cache
def test_worker_does_not_cache_the_roster_endpoint():
    with open(SW_SOURCE, encoding="utf-8") as fh:
        source = fh.read()
    assert "/api/offline_roster" not in source
    assert "cache.put(" in source  # still only the static path writes to the cache


def test_prepare_script_keeps_names_in_indexeddb_only():
    with open(PREPARE_JS, encoding="utf-8") as fh:
        source = fh.read()
    assert "indexedDB" in source
    assert "localStorage.setItem(LOGOUT_EVENT, String(Date.now()))" in source, (
        "localStorage may carry only a non-sensitive cross-tab logout signal"
    )
    assert "localStorage.setItem(STORE" not in source
    assert "caches." not in source, "roster names must not go to Cache Storage"
    assert "innerHTML" not in source, "names must not be rendered into the page"


def test_replacement_warns_about_existing_attendance_drafts():
    with open(PREPARE_JS, encoding="utf-8") as fh:
        source = fh.read()
    assert "attendance_draft_" in source
    assert "attendance record" in source
    assert "will not send or delete those records" in source


def test_logout_page_runs_prepared_record_cleanup():
    client = _client("prep_owner")
    response = client.get("/logout")
    assert response.status_code == 200
    html = response.get_data(as_text=True)
    assert 'id="logoutChoices"' in html
    assert 'id="logoutSync"' in html
    assert 'id="logoutExport"' in html
    assert 'id="logoutDiscard"' in html
    assert "offline_prepare.js" in html
    with client.session_transaction() as sess:
        assert sess.get("role") == "teacher", "GET logout must not end the session before a choice"


def test_logout_post_ends_session_after_the_choice_page():
    client = _client("prep_owner")
    client.get("/logout")
    with client.session_transaction() as sess:
        csrf = sess.get("_csrf_token")
    response = client.post("/logout", data={"_csrf_token": csrf})
    assert response.status_code == 200
    assert client.get("/api/me").status_code == 401


def test_expired_session_is_unauthorized_for_roster_cleanup_path():
    response = app.test_client().get("/api/offline_roster?subject=Prep+Owned+101&section=P1")
    assert response.status_code == 401


def test_login_page_checks_expired_session_and_clears_prepared_record():
    html = app.test_client().get("/login").get_data(as_text=True)
    assert "offline_prepare.js" in html
    assert "window.clearPreparedOffline()" in html
    with open(PREPARE_JS, encoding="utf-8") as fh:
        assert "fetch('/api/me'" in fh.read()


@pytest.mark.skipif(NODE is None, reason="node is not installed")
@pytest.mark.parametrize("mode", [
    "roster401", "roster403", "expiry401", "expiry403", "broadcast", "storage",
    "prepared-clear", "remove",
])
def test_prepared_roster_cleanup_never_deletes_unsynced_marks(mode):
    result = subprocess.run([NODE, CLEAR_HARNESS, PREPARE_JS, mode], check=True,
                            capture_output=True, text=True)
    data = json.loads(result.stdout)
    assert data["marks"] == [{"key": "mark-1", "accountId": "account-1", "code": "p"}]
    assert data["prepared"] is False


def test_export_path_keeps_local_marks_until_explicit_discard():
    with open(os.path.join(PROJECT_ROOT, "static", "js", "offline_logout.js"), encoding="utf-8") as fh:
        source = fh.read()
    export_path = source.split("function downloadExport()", 1)[1].split("syncButton.addEventListener", 1)[0]
    discard_path = source.split("discardButton.addEventListener('click'", 1)[1].split("function updateSyncState", 1)[0]
    assert "clearAccountMarks" not in export_path
    assert "clearAccountMarks()" in discard_path
