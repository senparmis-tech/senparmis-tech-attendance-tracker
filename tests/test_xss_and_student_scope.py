"""
Independent probes for two reported issues. Written BEFORE any fix, so a failure here is
evidence the issue is real and a pass is evidence it is not.

Claim 1 (stored XSS): user-entered text (student / subject / section / teacher names) reaches
inline `onclick` / `onsubmit` JavaScript, so a crafted name executes script in another
user's browser.

Claim 2 (cross-teacher student access): a teacher can VIEW or EDIT a student who belongs only
to another teacher's subject/section, by changing an id or a name, on web or mobile routes.

Every probe builds its own uniquely-named subject/student, so one probe's mutation cannot
silently change another probe's result. View probes look for a unique sentinel value
(a guardian phone number) rather than the student's name, because search pages echo back
the search query and that would produce a false positive.

Isolation: ATTENDANCE_DATA_DIR is redirected to a fresh temporary folder BEFORE flask_app,
auth or store are imported, so this file can never touch the real attendance database.
"""
import os
import re
import sys
import tempfile
import uuid
from html.parser import HTMLParser
from urllib.parse import quote

# Must happen before any application import (config.py reads this at import time).
_tmp = tempfile.mkdtemp(prefix="attendance_scope_probe_")
os.environ["ATTENDANCE_DATA_DIR"] = _tmp

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

import pytest  # noqa: E402

import auth  # noqa: E402
import flask_app  # noqa: E402
import store  # noqa: E402

app = flask_app.app

PROJECT_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TEMPLATES = os.path.join(PROJECT_ROOT, "templates")

SEC = "PROBE-1A"

ALPHA_USER, ALPHA_PW = "probe_alpha", "alphapass123"
BETA_USER, BETA_PW = "probe_beta", "betapass123"
ADMIN_USER, ADMIN_PW = "probe_admin", "adminpass12345"

XSS_SUBJECT = "XSS Probe 101"
SUBJECT_PAYLOAD = "Sub');alert(2);//"
SECTION_PAYLOAD = "S1');alert(3);//"
TEACHER_PAYLOAD = "Teach');alert(4);//"
STUDENT_PAYLOAD = "Rob');alert(1);//"


# ------------------------------------------------------------------ setup
def _ensure_teacher(username, password, display_name=None, is_admin=False):
    existing = next((t for t in store.list_teachers() if t["username"] == username), None)
    if existing:
        store.update_teacher_password(existing["id"], password)
        return existing["id"]
    return store.create_teacher(username, display_name or username, password, is_admin=is_admin)


def _ensure_subject(name, owner_id, section_name=SEC):
    if name not in store.load_data(include_archived=True):
        store.add_subject(name, "", teacher_id=owner_id, section_name=section_name)


@pytest.fixture(scope="module", autouse=True)
def accounts():
    """Create the teachers and the crafted-name entities these probes need."""
    store.ensure_db()
    alpha = _ensure_teacher(ALPHA_USER, ALPHA_PW)
    beta = _ensure_teacher(BETA_USER, BETA_PW)
    _ensure_teacher(ADMIN_USER, ADMIN_PW, is_admin=True)
    _ensure_teacher("probe_xss_teacher", "xsspass12345", display_name=TEACHER_PAYLOAD)

    _ensure_subject(XSS_SUBJECT, alpha)
    _ensure_subject(SUBJECT_PAYLOAD, alpha)
    if SECTION_PAYLOAD not in store.load_data(include_archived=True)[XSS_SUBJECT].get("sections", {}):
        try:
            store.add_section(XSS_SUBJECT, SECTION_PAYLOAD)
        except ValueError:
            pass

    store.add_students([XSS_SUBJECT], [STUDENT_PAYLOAD], section=SEC)
    yield {"alpha": alpha, "beta": beta}


# ------------------------------------------------------------------ helpers
def _client(username, password):
    c = app.test_client()
    auth._fails.clear()
    r = c.post("/login", data={"username": username, "password": password})
    assert r.status_code == 302, f"login failed for {username}"
    return c


def _csrf(c):
    with c.session_transaction() as sess:
        return sess.get("_csrf_token", "")


def _post_form(c, url, data):
    payload = dict(data)
    payload["_csrf_token"] = _csrf(c)
    return c.post(url, data=payload)


def _post_json(c, url, payload):
    return c.post(url, json=payload, headers={"X-CSRF-Token": _csrf(c)})


def _section_data(subject, section=SEC):
    sd = store.load_data(include_archived=True)[subject]
    secs = sd.get("sections") or {section: sd}
    return secs[section]


def _student_names(subject, section=SEC):
    return [s["name"] for s in _section_data(subject, section)["students"]]


def _enrollment_id(subject, name, section=SEC):
    for s in _section_data(subject, section)["students"]:
        if s["name"] == name:
            return s["row"]
    raise AssertionError(f"{name} not found in {subject}/{section}")


def _make_private_student(tag, owner_id):
    """A fresh subject+student owned by `owner_id`, with a unique sentinel contact value."""
    uniq = uuid.uuid4().hex[:8]
    subject = f"{tag} {uniq}"
    student = f"{tag} Student {uniq}"
    sentinel = f"0999-{uniq}-secret"
    store.add_subject(subject, "", teacher_id=owner_id, section_name=SEC)
    store.add_students([subject], [student], section=SEC)
    # Set the sentinel through the real route: works both before and after the fix.
    owner = _client(ALPHA_USER, ALPHA_PW)
    _post_form(owner, "/students/profile", {
        "old_name": student, "name": student, "guardian_phone": sentinel,
        "subject": subject, "section": SEC,
    })
    return subject, student, sentinel


class _InlineHandlers(HTMLParser):
    """Collects every on* attribute value, HTML-entity-decoded (as a browser would)."""

    def __init__(self):
        super().__init__()
        self.handlers = []

    def handle_starttag(self, tag, attrs):
        for key, value in attrs:
            if key.startswith("on") and value:
                self.handlers.append((tag, key, value))


def _handlers(page_html):
    parser = _InlineHandlers()
    parser.feed(page_html)
    return parser.handlers


def _script_payloads(page_html, marker):
    """Inline JS attributes whose decoded source contains the marker (i.e. injected code)."""
    return [(tag, attr, value) for tag, attr, value in _handlers(page_html) if marker in value]


# ------------------------------------------------------- claim 1: stored XSS
def test_student_name_cannot_reach_inline_javascript():
    c = _client(ALPHA_USER, ALPHA_PW)
    page = c.get("/students?subject=" + quote(XSS_SUBJECT)).get_data(as_text=True)
    assert "alert(1)" in page, "sanity: the crafted student row was not rendered at all"
    bad = _script_payloads(page, "alert(1)")
    assert not bad, f"student name reached executable JS: {bad[:2]}"


def test_subject_name_cannot_reach_inline_javascript():
    c = _client(ALPHA_USER, ALPHA_PW)
    page = c.get("/students?subject=" + quote(SUBJECT_PAYLOAD)).get_data(as_text=True)
    assert "alert(2)" in page, "sanity: the crafted subject page did not render"
    bad = _script_payloads(page, "alert(2)")
    assert not bad, f"subject name reached executable JS: {bad[:2]}"


def test_section_name_cannot_reach_inline_javascript():
    c = _client(ALPHA_USER, ALPHA_PW)
    page = c.get("/students?subject=" + quote(XSS_SUBJECT) + "&section=" + quote(SECTION_PAYLOAD))
    html = page.get_data(as_text=True)
    assert "alert(3)" in html, "sanity: the crafted section page did not render"
    bad = _script_payloads(html, "alert(3)")
    assert not bad, f"section name reached executable JS: {bad[:2]}"


def test_teacher_display_name_cannot_reach_inline_javascript(accounts):
    # The accounts table (and therefore this sink) is only rendered for admins.
    c = _client("probe_admin", ADMIN_PW)
    page = c.get("/teachers").get_data(as_text=True)
    assert "probe_xss_teacher" in page, "sanity: the accounts table was not rendered"
    assert "alert(4)" in page, "sanity: the crafted display name was not rendered"
    bad = _script_payloads(page, "alert(4)")
    assert not bad, f"teacher display name reached executable JS: {bad[:2]}"


def test_no_template_interpolates_data_into_inline_handlers():
    """Covers every sink, including ones a page test cannot easily construct (log, grades)."""
    offenders = []
    # Attribute position only: `(?<![\w-])` stops `content="..."` matching as `ontent="..."`.
    sink = re.compile(r'(?<![\w-])on[a-z]+\s*=\s*"[^"]*\{\{')
    for name in sorted(os.listdir(TEMPLATES)):
        if not name.endswith(".html"):
            continue
        with open(os.path.join(TEMPLATES, name), encoding="utf-8") as fh:
            for lineno, line in enumerate(fh, 1):
                if sink.search(line):
                    offenders.append(f"{name}:{lineno}")
    assert not offenders, "Jinja data interpolated into an inline JS attribute: " + ", ".join(offenders)


# --------------------------------------- claim 2: cross-teacher student access
def test_teacher_cannot_edit_another_teachers_student_via_web_profile(accounts):
    subject, student, _ = _make_private_student("WebEdit", accounts["alpha"])
    beta = _client(BETA_USER, BETA_PW)
    _post_form(beta, "/students/profile", {
        "old_name": student, "name": "Hijacked Web",
        "subject": subject, "section": SEC,
    })
    names = _student_names(subject)
    assert "Hijacked Web" not in names, f"beta renamed alpha's student: {names}"
    assert student in names


def test_teacher_cannot_edit_another_teachers_student_via_mobile_profile(accounts):
    subject, student, _ = _make_private_student("MobileEdit", accounts["alpha"])
    beta = _client(BETA_USER, BETA_PW)
    _post_json(beta, "/api/student_profile", {
        "old_name": student, "name": "Hijacked Mobile",
        "subject": subject, "section": SEC,
    })
    names = _student_names(subject)
    assert "Hijacked Mobile" not in names, f"beta renamed alpha's student: {names}"
    assert student in names


def test_teacher_cannot_remove_another_teachers_student_by_id(accounts):
    subject, student, _ = _make_private_student("RemoveId", accounts["alpha"])
    row = _enrollment_id(subject, student)
    beta = _client(BETA_USER, BETA_PW)
    _post_json(beta, "/api/students_remove", {
        "subject": subject, "section": SEC, "name": student, "row": row,
    })
    assert student in _student_names(subject), "beta removed alpha's student by id"


@pytest.mark.parametrize("page_path", ["lookup", "records", "students"])
def test_teacher_cannot_view_another_teachers_student_on_web(accounts, page_path):
    subject, student, sentinel = _make_private_student("ViewWeb", accounts["alpha"])
    beta = _client(BETA_USER, BETA_PW)
    urls = {
        "lookup": "/lookup?q=" + quote(student),
        "records": "/records?subject=" + quote(subject),
        "students": "/students?subject=" + quote(subject),
    }
    body = beta.get(urls[page_path]).get_data(as_text=True)
    assert sentinel not in body, f"alpha's student data leaked to beta on /{page_path}"


@pytest.mark.parametrize("api_path", ["lookup", "students", "students_section"])
def test_teacher_cannot_view_another_teachers_student_on_mobile(accounts, api_path):
    subject, student, sentinel = _make_private_student("ViewApi", accounts["alpha"])
    beta = _client(BETA_USER, BETA_PW)
    urls = {
        "lookup": "/api/lookup?q=" + quote(student),
        "students": "/api/students?subject=" + quote(subject),
        "students_section": "/api/students?subject=" + quote(subject) + "&section=" + quote(SEC),
    }
    body = beta.get(urls[api_path]).get_data(as_text=True)
    assert sentinel not in body, f"alpha's student data leaked to beta on {urls[api_path]}"
