"""Shared Mark/offline status wording and local mark count behavior."""
import json
import os
import shutil
import subprocess

import pytest

PROJECT_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
HARNESS = os.path.join(PROJECT_ROOT, "tests", "offline_status_harness.js")
STATUS_JS = os.path.join(PROJECT_ROOT, "static", "js", "offline_status.js")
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
