"""
Tests for safe error handling.

Every response must keep its status code and stay free of internals: no stack traces, file
paths, SQL or raw exception text. Unexpected errors are logged on the server instead.

ATTENDANCE_DATA_DIR is redirected to a fresh temporary folder BEFORE flask_app / auth / store
are imported, so this file never touches the real attendance database.
"""
import logging
import os
import sys
import tempfile

_tmp = tempfile.mkdtemp(prefix="attendance_errors_test_")
os.environ["ATTENDANCE_DATA_DIR"] = _tmp

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

import pytest  # noqa: E402
from flask import abort  # noqa: E402

import auth  # noqa: E402
import flask_app  # noqa: E402
import store  # noqa: E402

app = flask_app.app

ADMIN_USER, ADMIN_PW = "errors_admin", "errorspass123"

# Text that must never appear in a response, but must appear in the server log.
SECRET_PATH = r"C:\Users\parmi\app-data\attendance.db"
SECRET_SQL = "SELECT password_hash FROM teachers"

LEAK_MARKERS = [
    "Traceback",
    "RuntimeError",
    "attendance.db",
    "password_hash",
    "SELECT",
    "site-packages",
    "app-data",
    "store.py",
]


def _boom():
    raise RuntimeError(f"db failure reading {SECRET_PATH} while running {SECRET_SQL}")


@pytest.fixture(scope="module", autouse=True)
def _accounts():
    store.ensure_db()
    if not any(t["username"] == ADMIN_USER for t in store.list_teachers()):
        store.create_teacher(ADMIN_USER, "Errors Admin", ADMIN_PW, is_admin=True)
    yield


@pytest.fixture()
def client():
    c = app.test_client()
    auth._fails.clear()
    assert c.post("/login", data={"username": ADMIN_USER, "password": ADMIN_PW}).status_code == 302
    return c


@pytest.fixture()
def firm(monkeypatch):
    """Treat an unhandled error as a 500 response rather than re-raising it in the test."""
    monkeypatch.setitem(app.config, "PROPAGATE_EXCEPTIONS", False)


def _assert_no_leak(body):
    for marker in LEAK_MARKERS:
        assert marker not in body, f"response leaked {marker!r}\n---\n{body[:400]}"


# --------------------------------------------------- unexpected errors (500)
def test_web_500_shows_generic_page(client, firm, monkeypatch):
    monkeypatch.setitem(app.view_functions, "dashboard", _boom)
    r = client.get("/")
    assert r.status_code == 500
    body = r.get_data(as_text=True)
    assert "Something went wrong" in body
    assert "Error 500" in body
    _assert_no_leak(body)


def test_api_500_returns_generic_json(client, firm, monkeypatch):
    monkeypatch.setitem(app.view_functions, "api_dashboard", _boom)
    r = client.get("/api/dashboard")
    assert r.status_code == 500
    assert r.is_json, "an /api/ route must fail with JSON, not HTML"
    data = r.get_json()
    assert data["ok"] is False
    assert "Something went wrong" in data["error"]
    _assert_no_leak(r.get_data(as_text=True))


def test_unexpected_error_details_are_logged_on_the_server(client, firm, monkeypatch, caplog):
    monkeypatch.setitem(app.view_functions, "dashboard", _boom)
    with caplog.at_level(logging.ERROR):
        client.get("/")
    assert "RuntimeError" in caplog.text, "the traceback should be available server-side"
    assert "password_hash" in caplog.text, "the real error detail should be in the log"


# --------------------------------------------------------- 404 / 405 / 403
def test_web_404_uses_the_html_error_page(client):
    r = client.get("/definitely-not-a-page")
    assert r.status_code == 404
    body = r.get_data(as_text=True)
    assert "<html" in body.lower() and "Page not found" in body


def test_api_404_returns_json(client):
    r = client.get("/api/definitely-not-an-endpoint")
    assert r.status_code == 404
    assert r.is_json and r.get_json()["ok"] is False


def test_web_405_uses_the_html_error_page(client):
    r = client.get("/students/add")          # POST-only route
    assert r.status_code == 405
    body = r.get_data(as_text=True)
    assert "<html" in body.lower() and "Method not allowed" in body


def test_api_405_returns_json(client):
    r = client.get("/api/save")              # POST-only route
    assert r.status_code == 405
    assert r.is_json and r.get_json()["ok"] is False


def test_web_403_uses_the_html_error_page(client, monkeypatch):
    monkeypatch.setitem(app.view_functions, "dashboard", lambda: abort(403))
    r = client.get("/")
    assert r.status_code == 403
    body = r.get_data(as_text=True)
    assert "<html" in body.lower() and "Not allowed" in body


def test_api_403_returns_json(client, monkeypatch):
    monkeypatch.setitem(app.view_functions, "api_dashboard", lambda: abort(403))
    r = client.get("/api/dashboard")
    assert r.status_code == 403
    assert r.is_json and r.get_json()["ok"] is False


# --------------------------------------------------------------------- 413
def test_web_413_uses_the_html_error_page(client, monkeypatch):
    monkeypatch.setitem(app.config, "MAX_CONTENT_LENGTH", 512)
    r = client.post("/students/add", data={"names": "x" * 4000})
    assert r.status_code == 413
    body = r.get_data(as_text=True)
    assert "<html" in body.lower() and "Upload too large" in body


def test_api_413_returns_json(client, monkeypatch):
    monkeypatch.setitem(app.config, "MAX_CONTENT_LENGTH", 512)
    r = client.post("/api/save", data={"payload": "x" * 4000})
    assert r.status_code == 413
    assert r.is_json and r.get_json()["ok"] is False
