"""Shared Mark/offline status wording and local mark count behavior."""
import json
import os
import shutil
import subprocess

import pytest

PROJECT_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
HARNESS = os.path.join(PROJECT_ROOT, "tests", "offline_status_harness.js")
STATUS_JS = os.path.join(PROJECT_ROOT, "static", "js", "offline_status.js")
STATUS_CSS = os.path.join(PROJECT_ROOT, "static", "css", "offline-status.css")
OFFLINE_HTML = os.path.join(PROJECT_ROOT, "templates", "offline.html")
NODE = shutil.which("node")


@pytest.mark.skipif(NODE is None, reason="node is not installed")
@pytest.mark.parametrize("switch", ["on", "off"])
def test_shared_status_counts_union_without_duplicate_marks_and_explains_dates(switch):
    result = subprocess.run([NODE, HARNESS, STATUS_JS, switch], check=True,
                            capture_output=True, text=True)
    data = json.loads(result.stdout)
    assert data["connection"] == "No signal"
    assert "4 marks" in data["waiting"]
    assert len(data["list"]) == 3
    assert data["list"][1]["title"].startswith("2026-11-29")
    assert data["list"][1]["title"].endswith("1 mark")
    assert "Your sign-in ended" in data["list"][1]["message"]
    if switch == "on":
        assert "Sign in again" in data["list"][1]["message"]
    else:
        assert "Reconnect and sign in" in data["list"][1]["message"]
    assert data["list"][2]["title"].startswith("2026-11-30")
    assert data["list"][2]["title"].endswith("3 marks")
    assert "earlier save from this device may already have arrived" in data["list"][2]["message"]
    if switch == "off":
        assert "cannot be sent yet" in data["waiting"]
    else:
        assert "waiting to be sent" in data["waiting"]
    assert any(item["title"].endswith("Sent") for item in data["list"])


@pytest.mark.parametrize("width", [360, 440])
@pytest.mark.parametrize("scheme", ["light", "dark"])
def test_mobile_status_bar_stays_in_flow_and_uses_compact_spacing(width, scheme):
    assert width <= 480
    with open(STATUS_CSS, encoding="utf-8") as fh:
        css = fh.read()
    mobile = css.split("@media (max-width: 480px)", 1)[1].split("@media", 1)[0]
    assert ".offline-status-line" in mobile
    assert "position: static" in mobile
    assert "padding: 7px 9px" in mobile
    assert "font-size: 13px" in mobile
    if scheme == "dark":
        assert "@media (prefers-color-scheme: dark)" in css
    with open(OFFLINE_HTML, encoding="utf-8") as fh:
        html = fh.read()
    assert "Shared device warning: student names and saved marks are stored on this device" in html
