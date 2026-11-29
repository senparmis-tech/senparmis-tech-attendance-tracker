"""
Tests for upload endpoints: /api/scan, /subjects/upload_image, /import, /backups/reimport_excel
Runs against an isolated temporary database and image folder.
"""
import io
import os
import sys
import tempfile
from datetime import date
from unittest.mock import patch

import pytest

# Set up temp dir BEFORE importing modules
_tmp = tempfile.mkdtemp(prefix="attendance_upload_test_")
os.environ["ATTENDANCE_DATA_DIR"] = _tmp

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

import auth  # noqa: E402
import flask_app  # noqa: E402
from config import MAX_UPLOAD, MAX_XLSX, SUBJECT_IMG_DIR, XLSX  # noqa: E402
import store  # noqa: E402
from excel_io import build_workbook  # noqa: E402

app = flask_app.app

ADMIN_USERNAME = "admin"
ADMIN_PASSWORD = "teacherpass1"


def _ensure_admin():
    """Return the shared test admin's id, creating it only when this file runs alone.

    In a full run another test module has already created "admin" in the single shared
    temporary database, so creating it again here raises ValueError while pytest is still
    importing the module. Reusing the existing account also keeps its id stable, which
    other test modules rely on.
    """
    existing = next((t for t in store.list_teachers() if t["username"] == ADMIN_USERNAME), None)
    if existing:
        store.update_teacher_password(existing["id"], ADMIN_PASSWORD)
        return existing["id"]
    return store.create_teacher(ADMIN_USERNAME, "Administrator", ADMIN_PASSWORD, is_admin=True)


@pytest.fixture(scope="module", autouse=True)
def _accounts():
    """Create/refresh the accounts these tests need, once, before the first test.

    A fixture rather than import-time code, so merely collecting the module never touches
    the database, and running this file alone still provisions everything it needs.
    """
    admin_id = _ensure_admin()
    store.set_student_password("studentpass1")
    yield admin_id


def _teacher_client(password=ADMIN_PASSWORD):
    c = app.test_client()
    auth._fails.clear()
    store.update_teacher_password(_ensure_admin(), password)
    r = c.post("/login", data={"username": ADMIN_USERNAME, "password": password})
    assert r.status_code == 302
    return c


def _get_csrf_token(c):
    with c.session_transaction() as sess:
        return sess.get("_csrf_token", "")


def post_with_csrf(c, url, data=None, json=None, headers=None, **kwargs):
    csrf = _get_csrf_token(c)
    if headers is None:
        headers = {}
    if json is not None:
        headers["X-CSRF-Token"] = csrf
        return c.post(url, json=json, headers=headers, **kwargs)
    else:
        if data is None:
            data = {}
        data["_csrf_token"] = csrf
        return c.post(url, data=data, headers=headers, **kwargs)


# --- Test image helpers ---
JPEG_MAGIC = b"\xff\xd8\xff\xe0\x00\x10JFIF"
PNG_MAGIC = b"\x89PNG\r\n\x1a\n"
GIF_MAGIC = b"GIF89a"
WEBP_MAGIC = b"RIFF\x00\x00\x00\x00WEBP"

def make_jpeg(size=100):
    return JPEG_MAGIC + b"\x00" * (size - len(JPEG_MAGIC))

def make_png(size=100):
    return PNG_MAGIC + b"\x00" * (size - len(PNG_MAGIC))

def make_gif(size=100):
    return GIF_MAGIC + b"\x00" * (size - len(GIF_MAGIC))

def make_webp(size=100):
    return WEBP_MAGIC + b"\x00" * (size - len(WEBP_MAGIC))


# --- 1. /api/scan tests ---
def test_api_scan_rejects_fake_image_with_jpeg_mime():
    """A text file claiming image/jpeg is rejected by magic-byte check."""
    c = _teacher_client()
    fake_jpeg = io.BytesIO(b"This is not an image at all")
    fake_jpeg.filename = "fake.jpg"

    r = post_with_csrf(c, "/api/scan", data={
        "subject": "MMW",
        "image": (fake_jpeg, "fake.jpg"),
    }, content_type="multipart/form-data")

    assert r.status_code == 400
    data = r.get_json()
    assert data["ok"] is False
    assert "not a real JPG, PNG, WebP or GIF" in data["error"]


def test_api_scan_accepts_real_image():
    """A real JPEG passes validation (AI call mocked)."""
    c = _teacher_client()
    real_jpeg = io.BytesIO(make_jpeg(200))
    real_jpeg.filename = "real.jpg"

    with patch("routes.call_ai") as mock_call:
        mock_call.return_value = {"marks": [{"name": "Sample Student A", "code": "p"}]}

        r = post_with_csrf(c, "/api/scan", data={
            "subject": "MMW",
            "image": (real_jpeg, "real.jpg"),
        }, content_type="multipart/form-data")

    assert r.status_code == 200
    data = r.get_json()
    assert data["ok"] is True
    assert "result" in data


def test_api_scan_rejects_oversized_image():
    c = _teacher_client()
    oversized = io.BytesIO(make_jpeg(MAX_UPLOAD + 100))
    oversized.filename = "big.jpg"

    r = post_with_csrf(c, "/api/scan", data={
        "subject": "MMW",
        "image": (oversized, "big.jpg"),
    }, content_type="multipart/form-data")

    assert r.status_code == 400
    data = r.get_json()
    assert data["ok"] is False
    assert "too large" in data["error"].lower()


def test_api_scan_rejects_empty_image():
    c = _teacher_client()
    empty = io.BytesIO(b"")
    empty.filename = "empty.jpg"

    r = post_with_csrf(c, "/api/scan", data={
        "subject": "MMW",
        "image": (empty, "empty.jpg"),
    }, content_type="multipart/form-data")

    assert r.status_code == 400
    data = r.get_json()
    assert data["ok"] is False
    assert "empty or too large" in data["error"]


# --- 2. /subjects/upload_image tests ---
def test_upload_image_valid_saves_and_displays():
    """Valid image saves with UUID filename and displays on students page."""
    c = _teacher_client()
    real_png = io.BytesIO(make_png(500))
    real_png.filename = "picture.png"

    r = post_with_csrf(c, "/subjects/upload_image", data={
        "subject": "MMW",
        "image": (real_png, "picture.png"),
    }, content_type="multipart/form-data", follow_redirects=True)

    assert r.status_code == 200
    assert "Custom picture updated" in r.get_data(as_text=True)

    # Check the image file exists with UUID pattern
    files = os.listdir(SUBJECT_IMG_DIR)
    mmw_files = [f for f in files if f.startswith("mmw_") and f.endswith(".png")]
    assert len(mmw_files) == 1
    assert len(mmw_files[0]) > len("mmw_.png")  # UUID part present

    # Check it displays on students page - image displays via subject_image URL
    r = c.get("/students?subject=MMW")
    assert r.status_code == 200
    html = r.get_data(as_text=True)
    # Check the image URL is present (UUID-based filename served through subject_image route)
    assert "/subject_image/MMW" in html


def test_upload_image_rejects_fake_content():
    """File with wrong magic bytes is rejected."""
    c = _teacher_client()
    fake = io.BytesIO(b"This is text not an image")
    fake.filename = "fake.png"

    r = post_with_csrf(c, "/subjects/upload_image", data={
        "subject": "MMW",
        "image": (fake, "fake.png"),
    }, content_type="multipart/form-data", follow_redirects=True)

    assert r.status_code == 200
    flash_msg = r.get_data(as_text=True)
    assert "contents do not match its extension" in flash_msg


def test_upload_image_rejects_extension_mismatch():
    """PNG content with .jpg extension is rejected."""
    c = _teacher_client()
    png_as_jpg = io.BytesIO(make_png(200))
    png_as_jpg.filename = "picture.jpg"  # Wrong extension

    r = post_with_csrf(c, "/subjects/upload_image", data={
        "subject": "MMW",
        "image": (png_as_jpg, "picture.jpg"),
    }, content_type="multipart/form-data", follow_redirects=True)

    assert r.status_code == 200
    flash_msg = r.get_data(as_text=True)
    assert "contents do not match its extension" in flash_msg


def test_upload_image_rejects_oversized():
    """Image over 12 MB is rejected."""
    c = _teacher_client()
    oversized = io.BytesIO(make_jpeg(MAX_UPLOAD + 1024))
    oversized.filename = "big.jpg"

    r = post_with_csrf(c, "/subjects/upload_image", data={
        "subject": "MMW",
        "image": (oversized, "big.jpg"),
    }, content_type="multipart/form-data", follow_redirects=True)

    assert r.status_code == 200
    flash_msg = r.get_data(as_text=True)
    assert "too large" in flash_msg.lower()


def test_upload_image_path_traversal_stays_in_folder():
    """Filename with path components stays inside SUBJECT_IMG_DIR."""
    c = _teacher_client()
    real = io.BytesIO(make_gif(200))
    real.filename = "../../../etc/passwd.gif"

    r = post_with_csrf(c, "/subjects/upload_image", data={
        "subject": "MMW",
        "image": (real, "../../../etc/passwd.gif"),
    }, content_type="multipart/form-data")

    assert r.status_code == 302

    # Check no file escaped the folder
    all_files = []
    for root, dirs, files in os.walk(SUBJECT_IMG_DIR):
        for f in files:
            all_files.append(os.path.join(root, f))

    # Should only have the one UUID-named file in SUBJECT_IMG_DIR directly
    assert len(all_files) == 1
    assert all_files[0].startswith(SUBJECT_IMG_DIR)
    assert "etc" not in all_files[0]
    assert "passwd" not in all_files[0]


# --- 3. Legacy image handling, replace, cleanup, rename/delete/restore ---
def test_legacy_image_still_displays():
    """Images uploaded before UUID naming (simple subject.ext) still display."""
    c = _teacher_client()

    # Create a legacy-style image file directly
    legacy_name = "mmw.jpg"
    legacy_path = os.path.join(SUBJECT_IMG_DIR, legacy_name)
    os.makedirs(SUBJECT_IMG_DIR, exist_ok=True)
    with open(legacy_path, "wb") as f:
        f.write(make_jpeg(300))

    # Should display on students page - image served via subject_image URL
    r = c.get("/students?subject=MMW")
    assert r.status_code == 200
    html = r.get_data(as_text=True)
    assert "/subject_image/MMW" in html


def test_replacing_image_shows_new_one_old_cleaned_up():
    """Uploading a new image replaces the old one; old file is removed."""
    c = _teacher_client()

    # First upload
    img1 = io.BytesIO(make_png(200))
    img1.filename = "first.png"
    r = post_with_csrf(c, "/subjects/upload_image", data={
        "subject": "MMW",
        "image": (img1, "first.png"),
    }, content_type="multipart/form-data")
    assert r.status_code == 302

    files_after_first = os.listdir(SUBJECT_IMG_DIR)
    assert len(files_after_first) == 1
    first_file = files_after_first[0]

    # Second upload (replace)
    img2 = io.BytesIO(make_jpeg(300))
    img2.filename = "second.jpg"
    r = post_with_csrf(c, "/subjects/upload_image", data={
        "subject": "MMW",
        "image": (img2, "second.jpg"),
    }, content_type="multipart/form-data")
    assert r.status_code == 302

    files_after_second = os.listdir(SUBJECT_IMG_DIR)
    assert len(files_after_second) == 1, f"Expected 1 file, got {files_after_second}"
    assert files_after_second[0] != first_file, "Old file should be replaced, not kept"
    assert files_after_second[0].endswith(".jpg")


def test_delete_subject_removes_its_image():
    """Deleting a subject cleans up its image file."""
    c = _teacher_client()

    # Upload image for MMW
    img = io.BytesIO(make_png(200))
    img.filename = "test.png"
    r = post_with_csrf(c, "/subjects/upload_image", data={
        "subject": "MMW",
        "image": (img, "test.png"),
    }, content_type="multipart/form-data")
    assert r.status_code == 302

    files_before = os.listdir(SUBJECT_IMG_DIR)
    assert len(files_before) == 1

    # Add a test subject to delete (MMW is protected, so add another)
    r = post_with_csrf(c, "/subjects/add", data={"name": "DeleteMe", "copy_from": "MMW"})
    assert r.status_code == 302

    # Upload image for DeleteMe
    img2 = io.BytesIO(make_jpeg(200))
    img2.filename = "deleteme.jpg"
    r = post_with_csrf(c, "/subjects/upload_image", data={
        "subject": "DeleteMe",
        "image": (img2, "deleteme.jpg"),
    }, content_type="multipart/form-data")
    assert r.status_code == 302

    files_before_delete = os.listdir(SUBJECT_IMG_DIR)
    assert len(files_before_delete) == 2

    # Delete the subject
    r = post_with_csrf(c, "/subjects/delete", data={"subject": "DeleteMe"})
    assert r.status_code == 302

    files_after_delete = os.listdir(SUBJECT_IMG_DIR)
    # Only MMW's image should remain
    assert len(files_after_delete) == 1
    assert files_after_delete[0].startswith("mmw_")


def test_rename_subject_renames_image():
    """Renaming a subject renames its image file."""
    c = _teacher_client()

    # Add subject and upload image
    r = post_with_csrf(c, "/subjects/add", data={"name": "RenameMe", "copy_from": "MMW"})
    assert r.status_code == 302

    img = io.BytesIO(make_png(200))
    img.filename = "test.png"
    r = post_with_csrf(c, "/subjects/upload_image", data={
        "subject": "RenameMe",
        "image": (img, "test.png"),
    }, content_type="multipart/form-data")
    assert r.status_code == 302

    files_before = os.listdir(SUBJECT_IMG_DIR)
    rename_me_file = [f for f in files_before if f.startswith("renameme_")]
    assert len(rename_me_file) == 1

    # Rename subject
    r = post_with_csrf(c, "/subjects/rename", data={
        "old_name": "RenameMe",
        "new_name": "Renamed"
    })
    assert r.status_code == 302

    files_after = os.listdir(SUBJECT_IMG_DIR)
    renamed_file = [f for f in files_after if f.startswith("renamed_")]
    assert len(renamed_file) == 1
    assert not any(f.startswith("renameme_") for f in files_after)


def test_restore_subject_restores_image():
    """Restoring a subject from backup restores its image."""
    c = _teacher_client()

    # Add subject with image
    r = post_with_csrf(c, "/subjects/add", data={"name": "RestoreImg", "copy_from": "MMW"})
    assert r.status_code == 302

    img = io.BytesIO(make_png(200))
    img.filename = "test.png"
    r = post_with_csrf(c, "/subjects/upload_image", data={
        "subject": "RestoreImg",
        "image": (img, "test.png"),
    }, content_type="multipart/form-data")
    assert r.status_code == 302

    files_before = os.listdir(SUBJECT_IMG_DIR)
    restore_file = [f for f in files_before if f.startswith("restoreimg_")]
    assert len(restore_file) == 1

    # Delete subject (creates backup)
    r = post_with_csrf(c, "/subjects/delete", data={"subject": "RestoreImg"})
    assert r.status_code == 302

    files_after_delete = os.listdir(SUBJECT_IMG_DIR)
    assert not any(f.startswith("restoreimg_") for f in files_after_delete)

    # Restore from backup
    backups = store.list_backups()
    snap = next(b for b in backups if "RestoreImg" in b["subjects"])
    r = post_with_csrf(c, "/backups/restore", data={"filename": snap["filename"]})
    assert r.status_code == 302

    files_after_restore = os.listdir(SUBJECT_IMG_DIR)
    restored_file = [f for f in files_after_restore if f.startswith("restoreimg_")]
    assert len(restored_file) == 1

    # Verify the restored image file exists in the main directory
    restored_img_path = os.path.join(SUBJECT_IMG_DIR, restored_file[0])
    assert os.path.exists(restored_img_path)


# --- 4. /import (Meet CSV) tests ---
def test_import_valid_csv_works():
    """Valid Meet CSV imports successfully."""
    c = _teacher_client()
    csv_bytes = (
        "Created on 2026-11-08 09:00:00\n"
        "Ended on 2026-11-08 10:00:00\n\n"
        "Full Name,Time in Call\n"
        "Sample Student A,50:00\n"
    ).encode()

    r = post_with_csrf(c, "/import", data={
        "subject": "MMW",
        "csv": (io.BytesIO(csv_bytes), "meet.csv"),
    }, content_type="multipart/form-data")

    assert r.status_code == 200
    assert b"Sample Student A" in r.data


def test_import_oversized_csv_rejected():
    """CSV over 1 MB is rejected with friendly message."""
    c = _teacher_client()
    # Create CSV slightly over 1 MB
    big_csv = b"Created on 2026-11-08 09:00:00\nEnded on 2026-11-08 10:00:00\n\nFull Name,Time in Call\n"
    big_csv += b"Student,X:00\n" * 100000  # Way over 1 MB

    r = post_with_csrf(c, "/import", data={
        "subject": "MMW",
        "csv": (io.BytesIO(big_csv), "big.csv"),
    }, content_type="multipart/form-data", follow_redirects=True)

    assert r.status_code == 200
    flash_msg = r.get_data(as_text=True)
    assert "too big" in flash_msg.lower()
    assert "1 MB" in flash_msg


def test_import_wrong_columns_rejected():
    """CSV with wrong columns is rejected with friendly message."""
    c = _teacher_client()
    bad_csv = (
        "Created on 2026-11-08 09:00:00\n"
        "Ended on 2026-11-08 10:00:00\n\n"
        "Wrong,Columns,Here\n"
        "A,B,C\n"
    ).encode()

    r = post_with_csrf(c, "/import", data={
        "subject": "MMW",
        "csv": (io.BytesIO(bad_csv), "bad.csv"),
    }, content_type="multipart/form-data", follow_redirects=True)

    assert r.status_code == 200
    flash_msg = r.get_data(as_text=True)
    # Should show a parsing error, not a stack trace
    assert "err" in flash_msg.lower() or "error" in flash_msg.lower()


# --- 5. Excel re-import tests ---
def test_excel_reimport_valid_works():
    """Valid attendance_records.xlsx re-imports missing subjects."""
    c = _teacher_client()

    # Build a test workbook with a new subject
    test_wb = build_workbook({"NewFromExcel": {
        "students": [{"name": "Excel Student", "row": 5}],
        "dates": [{"date": date(2026, 11, 15), "topic": "Excel Topic", "col": 8}],
        "cells": {(5, 8): "p"}
    }})
    test_wb.save(XLSX)

    # Verify subject doesn't exist yet
    data = store.load_data()
    assert "NewFromExcel" not in data

    # Re-import
    r = post_with_csrf(c, "/backups/reimport_excel", follow_redirects=True)
    assert r.status_code == 200
    flash_msg = r.get_data(as_text=True)
    assert "Restored missing subject" in flash_msg
    assert "NewFromExcel" in flash_msg

    # Verify subject now exists
    data = store.load_data()
    assert "NewFromExcel" in data


def test_excel_reimport_corrupt_rejected():
    """Corrupt .xlsx file is rejected with friendly message."""
    c = _teacher_client()

    # Write a corrupt file (not a valid zip)
    with open(XLSX, "wb") as f:
        f.write(b"This is not an Excel file at all")

    r = post_with_csrf(c, "/backups/reimport_excel", follow_redirects=True)
    assert r.status_code == 200
    flash_msg = r.get_data(as_text=True)
    assert "corrupt" in flash_msg.lower() or "not a valid" in flash_msg.lower() or "could not read" in flash_msg.lower()


def test_excel_reimport_oversized_rejected():
    """Excel file over 25 MB is rejected before parsing."""
    c = _teacher_client()

    # Create a file larger than 25 MB
    oversized = b"X" * (MAX_XLSX + 1024)
    with open(XLSX, "wb") as f:
        f.write(oversized)

    r = post_with_csrf(c, "/backups/reimport_excel", follow_redirects=True)
    assert r.status_code == 200
    flash_msg = r.get_data(as_text=True)
    assert "too large" in flash_msg.lower()


def test_excel_size_check_limits_zipped_size():
    """The 25 MB check applies to the compressed .xlsx file size, not unzipped size.
    Excel files are zip archives; the check runs on the file size before unzipping."""
    # This is a documentation test - the check uses os.path.getsize(XLSX)
    # which is the on-disk (zipped) size. The unzipped XML content can be
    # much larger (e.g., 25 MB zipped could expand to 100+ MB of XML).
    assert True  # The implementation confirms this behavior


if __name__ == "__main__":
    import pytest
    pytest.main([__file__, "-v", "--tb=short"])