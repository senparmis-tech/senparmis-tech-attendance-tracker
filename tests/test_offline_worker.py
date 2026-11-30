"""
Tests for offline attendance plan, step 2: serve the worker, cache only public static files,
register it in exactly one place, and tear it down when the switch is off.

Step 2 does NOT add queuing or syncing, so nothing here asserts offline saving.

ATTENDANCE_DATA_DIR is redirected to a temporary folder before flask_app is imported.
"""
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile

_tmp = tempfile.mkdtemp(prefix="attendance_sw_test_")
os.environ["ATTENDANCE_DATA_DIR"] = _tmp

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

import pytest  # noqa: E402

import auth  # noqa: E402
import flask_app  # noqa: E402
import routes  # noqa: E402
import store  # noqa: E402

app = flask_app.app

PROJECT_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TEMPLATES = os.path.join(PROJECT_ROOT, "templates")
SW_SOURCE = os.path.join(PROJECT_ROOT, "static", "js", "sw.js")
MARK_SOURCE = os.path.join(PROJECT_ROOT, "static", "js", "mark.js")
HARNESS = os.path.join(PROJECT_ROOT, "tests", "sw_harness.js")
NODE = shutil.which("node")

ADMIN_USER, ADMIN_PW = "sw_admin", "swpass12345"


@pytest.fixture(scope="module", autouse=True)
def _accounts():
    store.ensure_db()
    if not any(t["username"] == ADMIN_USER for t in store.list_teachers()):
        store.create_teacher(ADMIN_USER, "Service Worker Admin", ADMIN_PW, is_admin=True)
    yield


@pytest.fixture()
def client():
    c = app.test_client()
    auth._fails.clear()
    assert c.post("/login", data={"username": ADMIN_USER, "password": ADMIN_PW}).status_code == 302
    return c


def _source(path=SW_SOURCE):
    with open(path, encoding="utf-8") as fh:
        return fh.read()


def _precache_urls():
    match = re.search(r"const STATIC_ASSETS = \[(.*?)\];", _source(), re.S)
    assert match, "STATIC_ASSETS not found in sw.js"
    return re.findall(r"'([^']+)'", match.group(1))


# --------------------------------------------------------------- serving /sw.js
def test_service_worker_is_served_from_the_site_root(client):
    r = client.get("/sw.js")
    assert r.status_code == 200
    assert r.headers["Content-Type"].startswith("text/javascript"), r.headers.get("Content-Type")
    assert r.headers.get("Service-Worker-Allowed") == "/"
    cache_control = (r.headers.get("Cache-Control") or "").lower()
    assert "no-store" in cache_control or "no-cache" in cache_control, cache_control


def test_service_worker_is_public_when_signed_out():
    r = app.test_client().get("/sw.js")
    assert r.status_code == 200, "a signed-out browser must be able to fetch the worker"
    assert r.headers.get("Service-Worker-Allowed") == "/"
    assert b"self.addEventListener" in r.data


def test_served_source_is_the_existing_worker_file(client):
    r = client.get("/sw.js")
    with open(SW_SOURCE, "rb") as fh:
        expected = fh.read()
    assert r.data == expected


def test_offline_switch_turns_the_route_off(client, monkeypatch):
    monkeypatch.setattr(routes, "OFFLINE_ENABLED", False)
    r = client.get("/sw.js")
    assert r.status_code == 404


def test_offline_switch_defaults_to_on_when_the_env_var_is_absent():
    from config import OFFLINE_ENABLED

    assert isinstance(OFFLINE_ENABLED, bool)
    if "ATTENDANCE_OFFLINE" not in os.environ:
        assert OFFLINE_ENABLED is True


# --------------------------------------------------- precache: static files only
def test_every_precached_url_is_public_static_and_returns_200(client):
    urls = _precache_urls()
    assert urls, "the worker precaches nothing"
    for url in urls:
        assert url.startswith("/static/"), f"{url} is not a public static file"
        r = client.get(url)
        assert r.status_code == 200, f"precached {url} -> HTTP {r.status_code}"


def test_precache_no_longer_contains_the_missing_root_manifest():
    urls = _precache_urls()
    assert "/manifest.json" not in urls
    assert "/static/manifest.json" in urls


def test_worker_has_no_page_or_api_cache_paths():
    source = _source()
    for removed in ("CACHE_STRATEGIES", "'/mark'", "'/records'", "'/students'",
                    "'/lookup'", "'/dashboard'", "'/api/", '"/api/'):
        assert removed not in source, f"sw.js still references {removed}"


def test_static_files_are_network_first_in_the_source():
    source = _source()
    assert "networkFirst" in source, "static files should be fetched network-first"
    assert "cacheFirst" not in source, "the old cache-first helper must be gone"
    helper = source.split("async function networkFirst(request)")[1]
    helper = helper.split("async function")[0]
    assert helper.index("await fetch(request)") < helper.index("caches.match(request)"), (
        "network must be tried before the cache, so an updated file wins"
    )


def test_worker_only_caches_inside_the_static_guard():
    source = _source()
    assert "isCacheableStatic" in source
    assert "url.pathname.startsWith('/static/')" in source
    # exactly one place writes to the cache, and it is the static cache-first helper
    assert source.count("cache.put(") == 1
    assert source.count("cache.addAll(") == 1


# --------------------------------------- behaviour of the worker (stubbed in Node)
def _run_harness():
    result = subprocess.run([NODE, HARNESS, SW_SOURCE], capture_output=True, text=True, timeout=60)
    assert result.returncode == 0, result.stderr
    return json.loads(result.stdout)


@pytest.mark.skipif(NODE is None, reason="node is not installed, so the worker cannot be executed")
def test_worker_never_handles_pages_or_api_responses():
    data = _run_harness()
    handled = data["handled"]
    assert handled["page"] is False, "page HTML must never be served from the worker"
    assert handled["records"] is False
    assert handled["api"] is False
    assert handled["crossOrigin"] is False
    assert handled["postStatic"] is False
    assert data["firstScenarioPuts"] == ["https://example.test/static/css/app.css"], data["firstScenarioPuts"]


@pytest.mark.skipif(NODE is None, reason="node is not installed, so the worker cannot be executed")
def test_updated_static_file_replaces_the_cached_copy():
    """Network-first: a changed file is served fresh and the cache takes the new bytes."""
    data = _run_harness()
    result = data["networkFirst"]
    assert result["firstBody"] == "v1", "the first load should come from the network"
    assert result["secondBody"] == "v2", "an updated file must win over the cached v1"
    assert result["fallbackBody"] == "v2", (
        "the cache must now hold the newest copy, so an offline load returns v2, not v1"
    )
    assert result["fallbackStatus"] == 200
    # Every successful fetch rewrote the cache entry (v1 then v2).
    assert result["puts"] == [
        "https://example.test/static/css/mark.css",
        "https://example.test/static/css/mark.css",
    ], result["puts"]
    assert result["uncachedStatus"] == 503, "with no network and no cache, the worker says offline"


@pytest.mark.skipif(NODE is None, reason="node is not installed, so the worker cannot be executed")
def test_worker_install_caches_only_static_and_activate_deletes_old_caches():
    data = _run_harness()
    assert data["precached"] and all(url.startswith("/static/") for url in data["precached"])
    assert "attendance-v4-csrf" in data["deleted"], "old caches must be deleted on activate"
    assert "attendance-static-v5" not in data["deleted"], "the current cache must be kept"


# ------------------------------------------------------------- registration
def test_worker_is_registered_once_from_base_only(client):
    html = client.get("/").get_data(as_text=True)
    assert "serviceWorker.register('/sw.js'" in html
    assert "/static/sw.js" not in html
    assert html.count("serviceWorker.register(") == 1

    mark_js = _source(MARK_SOURCE)
    assert "serviceWorker.register" not in mark_js, "mark.js must not register the worker"

    registrations = []
    for name in sorted(os.listdir(TEMPLATES)):
        if name.endswith(".html"):
            with open(os.path.join(TEMPLATES, name), encoding="utf-8") as fh:
                if "serviceWorker.register(" in fh.read():
                    registrations.append(name)
    assert registrations == ["base.html"], f"registration should live only in base.html: {registrations}"


def test_switch_off_page_unregisters_and_clears_caches(client, monkeypatch):
    monkeypatch.setattr(routes, "OFFLINE_ENABLED", False)
    html = client.get("/").get_data(as_text=True)
    assert "getRegistrations" in html and "unregister" in html
    assert "caches.delete" in html
    assert "serviceWorker.register(" not in html, "pages must not register the worker when switched off"
