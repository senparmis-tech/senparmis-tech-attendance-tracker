"""Foreground IndexedDB queue sync behavior using a small Node browser harness."""
import json
import os
import shutil
import subprocess

import pytest

PROJECT_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
HARNESS = os.path.join(PROJECT_ROOT, "tests", "offline_sync_harness.js")
SYNC_JS = os.path.join(PROJECT_ROOT, "static", "js", "offline_sync.js")
NODE = shutil.which("node")


def _run(mode):
    result = subprocess.run([NODE, HARNESS, SYNC_JS, mode], check=True,
                            capture_output=True, text=True)
    return json.loads(result.stdout)


@pytest.mark.skipif(NODE is None, reason="node is not installed")
def test_sync_posts_one_date_with_live_csrf_and_clears_only_after_success():
    result = _run("success")
    body = json.loads(result["requestOptions"]["body"])
    assert body["date"] == "2032-03-04" and body["base_version"] == 4
    assert body["clientId"] == "device-client-1" and body["queuedAt"] == 123
    assert body["marks"] == [{"row": 11, "name": "Student One", "code": "p", "clear": False}]
    assert result["requestOptions"]["headers"]["X-CSRF-Token"] == "live-test-token"
    assert result["csrfStored"] is False
    assert result["marks"] == []
    assert result["prepared"]["versions"]["2032-03-04"] == 5
    assert "Marks for 2032-03-04 were sent to school records" in result["status"]


@pytest.mark.skipif(NODE is None, reason="node is not installed")
@pytest.mark.parametrize("mode", ["skipped", "network", "auth401", "auth403"])
def test_sync_retains_items_when_skipped_conflicted_or_network_fails(mode):
    result = _run(mode)
    assert len(result["marks"]) == 1
    if mode == "skipped":
        assert result["marks"][0]["syncState"] == "needs_review"
        assert result["marks"][0]["skippedNames"] == ["Removed Student"]
        assert "Removed Student" in result["status"]
    elif mode in ("auth401", "auth403"):
        assert result["marks"][0]["syncState"] == "needs_sign_in"
        assert "Sign in again" in result["status"]
    else:
        assert result["marks"][0]["syncState"] == "network_error"
        assert "still on this device" in result["status"]


@pytest.mark.skipif(NODE is None, reason="node is not installed")
def test_conflict_cancel_keeps_queue_and_later_overwrite_uses_server_version():
    result = _run("conflict")
    assert result["cancelKeptMarks"] is True
    assert result["cancelState"]["syncState"] == "conflict"
    assert result["cancelState"]["conflictInfo"]["version"] == 5
    assert result["reopened"] is True
    assert result["conflictDialogOpen"] is False
    assert result["conflictDate"] == "Date: 2032-03-04"
    assert any("Student One" in line and "school records say Absent" in line
               for line in result["conflictDifferences"])
    assert any("Added Student" in line for line in result["conflictDifferences"])
    assert any("Topic" in line and "New topic" in line for line in result["conflictDifferences"])
    assert result["requestCount"] == 2
    assert result["finalBaseVersion"] == 5
    assert result["marks"] == []


def test_offline_summary_uses_singular_mark_wording():
    path = os.path.join(PROJECT_ROOT, "static", "js", "offline_status.js")
    with open(path, encoding="utf-8") as fh:
        source = fh.read()
    assert "count === 1 ? ' mark' : ' marks'" in source
    assert "on this device, not sent" in source
