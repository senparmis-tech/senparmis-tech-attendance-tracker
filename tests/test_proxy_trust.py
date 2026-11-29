"""Proxy trust and client-IP lockout regression tests.

Each mode runs in a fresh interpreter and temporary database so importing the
Flask app with one proxy setting cannot contaminate the other setting.
"""
import os
import subprocess
import sys
import tempfile
from pathlib import Path


PROJECT_ROOT = Path(__file__).resolve().parents[1]


_CHILD_TEST = r'''\
import os
import tempfile

os.environ["ATTENDANCE_DATA_DIR"] = tempfile.mkdtemp(prefix="attendance_proxy_test_")
os.environ["ATTENDANCE_SECRET_KEY"] = "test-secret-key-that-is-at-least-32-bytes-long"

import auth
import flask_app
import store

app = flask_app.app
app.config.update(TESTING=True)
store.ensure_db()

trusted = os.environ.get("ATTENDANCE_TRUSTED_PROXY", "0") == "1"
assert app.config["SESSION_COOKIE_SECURE"] is trusted

# The local setup endpoint must not be reachable by spoofing localhost in XFF.
# In proxy mode, the last forwarded value represents the address appended by
# PythonAnywhere; the earlier forged value must be ignored.
setup_client = app.test_client()
setup_headers = {"X-Forwarded-For": "127.0.0.1, 203.0.113.44"}
setup_response = setup_client.get(
    "/setup", headers=setup_headers,
    environ_overrides={"REMOTE_ADDR": "10.0.0.5" if trusted else "203.0.113.44"},
)
assert setup_response.status_code == 403, (trusted, setup_response.status_code)

# The same remote IP remains locked when an attacker varies the forged first
# X-Forwarded-For value. A different resolved client gets an independent bucket.
store.create_teacher("admin", "Administrator", "teacher-password", is_admin=True)
auth._fails.clear()
client = app.test_client()
peer = "10.0.0.5" if trusted else "203.0.113.44"
for forged in ("198.51.100.1", "198.51.100.2", "198.51.100.3", "198.51.100.4", "198.51.100.5"):
    headers = {"X-Forwarded-For": f"{forged}, 203.0.113.44"} if trusted else {"X-Forwarded-For": forged}
    response = client.post("/login", data={"username": "admin", "password": "wrong"},
                           headers=headers, environ_overrides={"REMOTE_ADDR": peer})
    assert response.status_code == 200
headers = {"X-Forwarded-For": "192.0.2.200, 203.0.113.44"} if trusted else {"X-Forwarded-For": "192.0.2.200"}
locked = client.post("/login", data={"username": "admin", "password": "wrong"},
                     headers=headers, environ_overrides={"REMOTE_ADDR": peer})
assert b"Too many wrong passwords" in locked.data

other = app.test_client()
other_headers = {"X-Forwarded-For": "192.0.2.200, 203.0.113.45"} if trusted else {"X-Forwarded-For": "192.0.2.200"}
other_response = other.post("/login", data={"username": "admin", "password": "wrong"},
                            headers=other_headers,
                            environ_overrides={"REMOTE_ADDR": "10.0.0.5" if trusted else "203.0.113.45"})
assert b"Too many wrong passwords" not in other_response.data

# Local HTTP login remains usable when trust is off. The cookie flag follows
# the setting exactly in both modes.
local = app.test_client()
login = local.post("/login", data={"username": "admin", "password": "teacher-password"},
                   environ_overrides={"REMOTE_ADDR": "127.0.0.1"})
assert login.status_code == 302
cookie = login.headers.get("Set-Cookie", "")
assert ("Secure" in cookie) is trusted, cookie

# Authenticated local-only endpoints must reject an external client even if
# XFF claims localhost. CSRF is supplied so these assertions test locality.
local_admin = app.test_client()
login = local_admin.post("/login", data={"username": "admin", "password": "teacher-password"},
                         environ_overrides={"REMOTE_ADDR": "127.0.0.1"})
assert login.status_code == 302
with local_admin.session_transaction() as session:
    csrf = session.get("_csrf_token", "")
external_peer = "10.0.0.5" if trusted else "203.0.113.44"
for path, payload in (("/api/set_key", {"key": "A" * 40}), ("/api/open", {"what": "folder"})):
    headers = {"X-CSRF-Token": csrf, "X-Forwarded-For": "127.0.0.1, 203.0.113.44"}
    response = local_admin.post(path, json=payload, headers=headers,
                                environ_overrides={"REMOTE_ADDR": external_peer})
    assert response.status_code == 403, (trusted, path, response.status_code)

print("PASS trusted_proxy=%s secure_cookie=%s lockout_ip_isolated=true forged_xff_blocked=true" %
      (trusted, app.config["SESSION_COOKIE_SECURE"]))
'''


def test_proxy_modes_in_isolated_processes():
    for enabled in ("default", "0", "1"):
        env = os.environ.copy()
        if enabled == "default":
            env.pop("ATTENDANCE_TRUSTED_PROXY", None)
        else:
            env["ATTENDANCE_TRUSTED_PROXY"] = enabled
        env.pop("ATTENDANCE_DATA_DIR", None)
        result = subprocess.run(
            [sys.executable, "-c", _CHILD_TEST],
            cwd=PROJECT_ROOT,
            env=env,
            text=True,
            capture_output=True,
            timeout=45,
        )
        assert result.returncode == 0, (
            f"ATTENDANCE_TRUSTED_PROXY={enabled}\n"
            f"stdout:\n{result.stdout}\nstderr:\n{result.stderr}"
        )
        assert "PASS trusted_proxy=" in result.stdout
