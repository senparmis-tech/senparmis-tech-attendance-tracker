"""Offline mark persistence and expiry behavior using the Node browser harness."""
import json
import os
import shutil
import subprocess

import pytest

PROJECT_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
HARNESS = os.path.join(PROJECT_ROOT, "tests", "offline_marking_harness.js")
OFFLINE_JS = os.path.join(PROJECT_ROOT, "static", "js", "offline.js")
NODE = shutil.which("node")


def _run(mode):
    result = subprocess.run([NODE, HARNESS, OFFLINE_JS, mode], check=True,
                            capture_output=True, text=True)
    return json.loads(result.stdout)


@pytest.mark.skipif(NODE is None, reason="node is not installed")
def test_today_mark_is_saved_immediately_and_restored_after_reopen_without_network():
    result = _run("persist")
    assert result["networkRequests"] == 0
    assert result["persistedAfterReload"] is True
    assert result["legacyDraftWasLocked"] is True
    assert result["marks"] == [{
        "key": result["marks"][0]["key"],
        "accountId": "account-1",
        "subject": "Science",
        "section": "Grade 6",
        "date": result["date"],
        "enrollment_id": 11,
        "name": "Student One",
        "code": "p",
        "base_version": 4,
        "clientId": "device-client-1",
        "queuedAt": result["marks"][0]["queuedAt"],
        "updatedAt": result["marks"][0]["updatedAt"],
    }]


@pytest.mark.skipif(NODE is None, reason="node is not installed")
def test_expired_preparation_is_read_only_but_existing_marks_remain_visible():
    result = _run("expired")
    assert result["networkRequests"] == 0
    assert result["expiredWasLocked"] is True
    assert result["retainedExisting"] is True
    assert result["marks"][0]["code"] == "x"


@pytest.mark.skipif(NODE is None, reason="node is not installed")
def test_existing_mark_js_draft_blocks_duplicate_offline_editing():
    result = _run("legacy")
    assert result["networkRequests"] == 0
    assert result["legacyDraftWasLocked"] is True
    assert result["marks"] == []
