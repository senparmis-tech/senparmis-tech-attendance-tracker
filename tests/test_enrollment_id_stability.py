"""
Offline plan, step 3: are enrollment ids stable enough to store on a device?

Every test runs on a temporary database (ATTENDANCE_DATA_DIR is set before the app imports).
Nothing here changes app code or the schema. The tests in the first half record what the code
does today; the `xfail(strict=True)` tests record the safety property the offline plan needs.
A strict xfail that starts passing (XPASS) means the unsafe behaviour was fixed and this file
needs updating - that is intentional.

Why it matters: the offline plan stores a row's `enrollment id` + name and echoes them back at
sync. If an id can be reused for a different student, an id alone is never an identity.
"""
import os
import sys
import tempfile
import uuid
from datetime import date

_tmp = tempfile.mkdtemp(prefix="attendance_id_stability_")
os.environ["ATTENDANCE_DATA_DIR"] = _tmp

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

import pytest  # noqa: E402

import config  # noqa: E402
import db  # noqa: E402
import store  # noqa: E402
from excel_io import build_workbook  # noqa: E402

SEC = "P1"


# ------------------------------------------------------------------ helpers
def _unique(prefix):
    return f"{prefix} {uuid.uuid4().hex[:6]}"


def _subject(prefix):
    name = _unique(prefix)
    store.add_subject(name, "", section_name=SEC)
    return name


def _rows(subject):
    """[(enrollment_id, student_name, section_name)] for a subject."""
    sd = store.load_data(include_archived=True)[subject]
    sections = sd.get("sections") or {}
    out = []
    for section_name, section in sections.items():
        out += [(s["row"], s["name"], section_name) for s in section["students"]]
    return sorted(out)


def _row_of(subject, name):
    for row, student_name, _section in _rows(subject):
        if student_name == name:
            return row
    raise AssertionError(f"{name} is not enrolled in {subject}: {_rows(subject)}")


def _student_id_of(subject, name):
    row = _row_of(subject, name)
    conn = db.connect()
    try:
        return conn.execute("SELECT student_id FROM enrollments WHERE id = ?", (row,)).fetchone()[0]
    finally:
        conn.close()


def _names(subject):
    return [name for _row, name, _section in _rows(subject)]


# ------------------------------------------- recorded behaviour (what happens)
def test_rename_student_keeps_the_enrollment_id():
    subject = _subject("Rename")
    store.add_students([subject], ["Before"], section=SEC)
    old_id = _row_of(subject, "Before")

    store.update_student_profile("Before", new_name="After", subject=subject, section=SEC)

    assert _row_of(subject, "After") == old_id
    assert "Before" not in _names(subject)


def test_remove_then_readd_gets_a_new_id_when_it_was_not_the_newest():
    subject = _subject("Readd")
    store.add_students([subject], ["First", "Second"], section=SEC)   # Second is newest
    old_id = _row_of(subject, "First")

    store.remove_student(subject, old_id, "First", False, section=SEC)
    store.add_students([subject], ["First"], section=SEC)

    assert _row_of(subject, "First") != old_id, "a newer row exists, so max+1 is used"


def test_deleting_the_newest_enrollment_reuses_its_id_for_a_different_student():
    """Recorded behaviour (unsafe): the freed highest id goes to the next insert."""
    subject = _subject("Newest")
    store.add_students([subject], ["Keep", "Newest"], section=SEC)
    old_id = _row_of(subject, "Newest")

    store.remove_student(subject, old_id, "Newest", False, section=SEC)
    store.add_students([subject], ["Different"], section=SEC)

    assert "Newest" not in _names(subject)
    assert _row_of(subject, "Different") == old_id, "the id now belongs to a different student"


def test_recreated_section_reuses_the_id_for_the_same_student():
    subject = _subject("Section")
    store.add_section(subject, "P2")
    store.add_students([subject], ["Section Student"], section="P2")
    old_id = _row_of(subject, "Section Student")

    store.delete_section(subject, "P2")
    store.add_section(subject, "P2")
    store.add_students([subject], ["Section Student"], section="P2")

    assert _row_of(subject, "Section Student") == old_id


def test_readded_subject_reuses_ids_for_different_students():
    subject = _subject("Subject")
    store.add_students([subject], ["Old One", "Old Two"], section=SEC)
    first_id = _row_of(subject, "Old One")

    store.delete_subject(subject)
    store.add_subject(subject, "", section_name=SEC)
    store.add_students([subject], ["Brand New"], section=SEC)

    assert _row_of(subject, "Brand New") == first_id, "ids restart from the lowest free value"


def test_backup_restore_reuses_the_id_of_the_discarded_enrollment():
    subject = _subject("Backup")
    store.add_students([subject], ["Kept"], section=SEC)
    store.backup_workbook("idstability", min_gap_min=0)
    snapshot = next(b for b in store.list_backups() if "idstability" in b["filename"])

    store.add_students([subject], ["After Snapshot"], section=SEC)
    discarded_id = _row_of(subject, "After Snapshot")

    store.restore_backup(snapshot["filename"])
    assert "After Snapshot" not in _names(subject)

    store.add_students([subject], ["After Restore"], section=SEC)
    assert _row_of(subject, "After Restore") == discarded_id


def test_excel_reimport_reuses_the_same_ids_after_the_subject_is_deleted():
    subject = _unique("Excel")
    workbook = build_workbook({subject: {
        "students": [{"name": "Excel A", "row": 5}, {"name": "Excel B", "row": 6}],
        "dates": [], "cells": {},
    }})
    workbook.save(config.XLSX)

    store.reimport_from_excel()
    first_ids = [_row_of(subject, "Excel A"), _row_of(subject, "Excel B")]

    store.delete_subject(subject)
    store.reimport_from_excel()

    assert [_row_of(subject, "Excel A"), _row_of(subject, "Excel B")] == first_ids


def test_student_id_is_reused_for_a_different_student():
    subject = _subject("StudentId")
    store.add_students([subject], ["Person One"], section=SEC)
    first_student_id = _student_id_of(subject, "Person One")

    store.remove_student(subject, _row_of(subject, "Person One"), "Person One", False, section=SEC)
    store.add_students([subject], ["Person Two"], section=SEC)

    assert _student_id_of(subject, "Person Two") == first_student_id


# ------------------------------------- the safety property the plan needs
@pytest.mark.xfail(
    strict=True,
    reason="enrollments.id is INTEGER PRIMARY KEY without AUTOINCREMENT, so SQLite reuses "
           "the highest freed id for a different student",
)
def test_enrollment_ids_are_not_reused_for_a_different_student():
    subject = _subject("SafetyNewest")
    store.add_students([subject], ["Keep", "To Delete"], section=SEC)
    old_id = _row_of(subject, "To Delete")

    store.remove_student(subject, old_id, "To Delete", False, section=SEC)
    store.add_students([subject], ["Different Student"], section=SEC)

    assert _row_of(subject, "Different Student") != old_id


@pytest.mark.xfail(
    strict=True,
    reason="deleting and re-adding a subject lets new students inherit the old ids",
)
def test_enrollment_ids_survive_a_subject_delete_and_readd():
    subject = _subject("SafetySubject")
    store.add_students([subject], ["Original"], section=SEC)
    old_id = _row_of(subject, "Original")

    store.delete_subject(subject)
    store.add_subject(subject, "", section_name=SEC)
    store.add_students([subject], ["Replacement"], section=SEC)

    assert _row_of(subject, "Replacement") != old_id


@pytest.mark.xfail(
    strict=True,
    reason="students.id is also INTEGER PRIMARY KEY without AUTOINCREMENT",
)
def test_student_ids_are_not_reused_for_a_different_student():
    subject = _subject("SafetyStudentId")
    store.add_students([subject], ["First Person"], section=SEC)
    first_id = _student_id_of(subject, "First Person")

    store.remove_student(subject, _row_of(subject, "First Person"), "First Person", False, section=SEC)
    store.add_students([subject], ["Second Person"], section=SEC)

    assert _student_id_of(subject, "Second Person") != first_id


# ------------------------------ does the name check contain the damage today?
def test_stale_id_with_a_different_name_does_not_mark_the_new_student():
    """apply_marks accepts a row id only when the name at that row also matches."""
    subject = _subject("Mitigate")
    store.add_students([subject], ["Keep", "Old Name"], section=SEC)
    old_id = _row_of(subject, "Old Name")

    store.remove_student(subject, old_id, "Old Name", False, section=SEC)
    store.add_students([subject], ["New Name"], section=SEC)
    assert _row_of(subject, "New Name") == old_id, "precondition: the id was reused"

    result = store.apply_marks(subject, date(2026, 1, 5), "probe",
                               [{"row": old_id, "name": "Old Name", "code": "x"}])

    assert [c[0] for c in result["changes"]] == [], "the stale row must not be applied"
    section = store.load_data()[subject]
    day = next(d for d in section["dates"] if d["date"] == date(2026, 1, 5))
    for student in section["students"]:
        assert section["cells"].get((student["row"], day["col"]), "") == "", (
            "no student should have received the stale mark"
        )
