"""
Flask application object and session/secret-key setup.
"""
import os
import secrets
from datetime import timedelta

from flask import Flask

from config import MAX_UPLOAD, SECRET_FILE, TRUSTED_PROXY

app = Flask(__name__)

# Trust the proxy for scheme and other headers (only on PythonAnywhere when TRUSTED_PROXY is True)
if TRUSTED_PROXY:
    from werkzeug.middleware.proxy_fix import ProxyFix
    app.wsgi_app = ProxyFix(app.wsgi_app, x_for=1, x_proto=1)


def load_secret():
    env = os.environ.get("ATTENDANCE_SECRET_KEY", "").strip()
    if len(env) >= 32:
        return env
    try:
        with open(SECRET_FILE, encoding="utf-8") as f:
            s = f.read().strip()
        if len(s) >= 32:
            return s
    except OSError:
        pass
    s = secrets.token_hex(32)
    try:
        with open(SECRET_FILE, "w", encoding="utf-8") as f:
            f.write(s)
    except OSError:
        pass
    return s


app.secret_key = load_secret()
app.config.update(SESSION_COOKIE_HTTPONLY=True, SESSION_COOKIE_SAMESITE="Lax",
                  PERMANENT_SESSION_LIFETIME=timedelta(hours=12),
                  SESSION_COOKIE_SECURE=TRUSTED_PROXY)
app.config["MAX_CONTENT_LENGTH"] = MAX_UPLOAD * 4
