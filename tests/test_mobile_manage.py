"""
Tests for the JSON endpoints the Android app uses to manage students, grades, terms and accounts.
Runs against an isolated temporary folder so the real database is never touched.
"""
import os
import sys
import tempfile

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
_tmp = tempfile.mkdtemp(prefix="attendance_test_mobile_")
os.environ["ATTENDANCE_DATA_DIR"] = _tmp

import flask_app  # noqa: E402
import auth  # noqa: E402
import store  # noqa: E402

app = flask_app.app

# Create teacher and student accounts with hashed passwords in the temp database
# so that verify_student_password and verify_teacher work without env var fallbacks.
try:
    teacher = store.create_teacher("admin", "Administrator", "teacherpass1", is_admin=True)
except ValueError:
    teacher = None  # already exists (another test module may share this DB)
store.set_student_password("studentpass1")


def _get_csrf(c):
    with c.session_transaction() as sess:
        return sess.get("_csrf_token", "")

def api_post(c, url, json=None, **kwargs):
    """POST to /api/* with X-CSRF-Token header from the session."""
    headers = kwargs.pop("headers", {}) or {}
    headers["X-CSRF-Token"] = _get_csrf(c)
    return c.post(url, json=json, headers=headers, **kwargs)

def _teacher():
    c = app.test_client()
    auth._fails.clear()
    # Login via /api/login using DB-verified teacher password (not env var fallback)
    assert c.post("/api/login", json={"username": "admin", "password": "teacherpass1"}).status_code == 200
    return c


def test_students_and_sections_api():
    c = _teacher()
    import auth as _auth
    _auth._fails.clear()
    assert api_post(c, "/api/subject_add", json={"name": "Mob 101", "section_name": "M1"}).get_json()["ok"]
    r = api_post(c, "/api/students_add", json={"subject": "Mob 101", "section": "M1", "names": ["Ana Cruz", "Ben Lee"]})
    assert r.get_json()["added"] == 2
    s = c.get("/api/students?subject=Mob+101&section=M1").get_json()
    assert [x["name"] for x in s["rows"]] == ["Ana Cruz", "Ben Lee"]
    r = api_post(c, "/api/student_profile", json={"old_name": "Ana Cruz", "name": "Ana Cruz", "student_no": "2026-1",
                                              "guardian_name": "Mrs Cruz", "subject": "Mob 101"})
    assert r.get_json()["ok"]
    s = c.get("/api/students?subject=Mob+101&section=M1").get_json()
    assert s["rows"][0]["student_no"] == "2026-1"
    assert api_post(c, "/api/section_add", json={"subject": "Mob 101", "section": "M2"}).get_json()["ok"]
    assert api_post(c, "/api/section_rename", json={"subject": "Mob 101", "old_section": "M2", "new_section": "M3"}).get_json()["ok"]
    assert api_post(c, "/api/section_delete", json={"subject": "Mob 101", "section": "M3"}).get_json()["ok"]
    r = api_post(c, "/api/students_remove", json={"subject": "Mob 101", "section": "M1", "name": "Ben Lee"})
    assert r.get_json()["ok"]
    assert api_post(c, "/api/subject_delete", json={"subject": "Mob 101"}).get_json()["ok"]


def test_grade_setup_and_terms_api():
    c = _teacher()
    api_post(c, "/api/subject_add", json={"name": "Mob 202", "section_name": "M1"})
    api_post(c, "/api/students_add", json={"subject": "Mob 202", "section": "M1", "names": ["Cy Dee"]})
    bad = api_post(c, "/api/grade_weights", json={"subject": "Mob 202", "section": "M1", "exam": 60, "quiz": 60, "activity": 10})
    assert bad.status_code == 400 and not bad.get_json()["ok"]
    ok = api_post(c, "/api/grade_weights", json={"subject": "Mob 202", "section": "M1", "exam": 40, "quiz": 40, "activity": 20})
    assert ok.get_json()["ok"]
    assert api_post(c, "/api/grade_item_add", json={"subject": "Mob 202", "section": "M1", "category": "quiz",
                                                "title": "Q1", "max_score": 20}).get_json()["ok"]
    gb = c.get("/api/grades?subject=Mob+202&section=M1").get_json()
    assert gb["weights"]["exam"] == 40.0 and gb["items"][0]["title"] == "Q1"
    p = c.get("/api/periods?subject=Mob+202&section=M1").get_json()
    assert p["ok"] and p["current_id"] and p["next_term"]
    lock = api_post(c, "/api/period_lock", json={"subject": "Mob 202", "section": "M1", "semester": "1st Sem",
                                             "term": "Prelim", "next_semester": "1st Sem", "next_term": "Midterm"})
    assert lock.get_json()["ok"]
    p = c.get("/api/periods?subject=Mob+202&section=M1").get_json()
    assert [x["locked"] for x in p["periods"]] == [True, False]
    assert c.get("/api/log").get_json()["ok"]
    assert api_post(c, "/api/subject_delete", json={"subject": "Mob 202"}).get_json()["ok"]


def test_accounts_api_rules():
    c = _teacher()
    assert c.get("/api/teachers").get_json()["is_admin"] is True
    r = api_post(c, "/api/teacher_add", json={"username": "mobteacher", "display_name": "Mob T", "password": "mobpassword1"})
    assert r.get_json()["ok"]
    tid = next(t["id"] for t in c.get("/api/teachers").get_json()["teachers"] if t["username"] == "mobteacher")

    t = app.test_client()
    assert t.post("/api/login", json={"username": "mobteacher", "password": "mobpassword1"}).get_json()["ok"]
    assert api_post(t, "/api/teacher_add", json={"username": "x1", "password": "xxxxxxxx1"}).status_code == 403
    assert t.get("/api/teachers").get_json()["teachers"] == []
    assert api_post(t, "/api/teacher_password", json={"teacher_id": tid, "password": "newpassword12"}).get_json()["ok"]
    assert t.get("/api/me").status_code == 200            # own sign-in stays valid after the change

    assert api_post(c, "/api/teacher_delete", json={"teacher_id": tid}).get_json()["ok"]
