"""
Page and JSON API routes for marking, records, scanning, Meet import, students, log, and files.
"""
import base64
import io
import os
import re
import sys
import uuid
import subprocess
from datetime import date, datetime, timedelta

from flask import flash, g, jsonify, redirect, render_template, request, send_file, url_for

from ai_scan import AIError, call_ai, get_api_key, normalize_scan, provider_of
from config import (API_KEY_FILE, BASE_DIR, DB_FILE, LOG_FILE, LOW_RATE, MAX_CSV,
                    MAX_IMAGES, MAX_UPLOAD, MEET_PRESENT_PCT, OFFLINE_ENABLED,
                    OFFLINE_PREPARE, OFFLINE_QUEUE, SUBJECT_IMG_DIR, XLSX)
from helpers import image_kind, image_ok_for
from excel_io import build_workbook
from store import (FileLocked, add_grade_item, add_section, add_students,
                   add_subject, apply_marks, archive_subject, backup_workbook, delete_date,
                   delete_grade_item, delete_section, delete_subject,
                   ensure_db, get_subject_image_file, is_subject_archived, list_archived_subjects,
                   get_session_versions, list_backups, list_periods,
                   load_data, load_grades, load_period_data, reimport_from_excel,
                   remove_student, remove_subject_image, rename_section, rename_subject,
                   rename_subject_image, restore_backup, save_grade_scores, save_grade_weights,
                   SEMESTER_NAMES, TERM_NAMES,
                   set_weights_lock, student_stats, subject_image_url,
                   unarchive_subject, update_student_profile)
from helpers import (LETTER, clean_name, clean_sheet_name, log_change,
                     parse_iso, read_log, safe_text, short_list)
from meet_import import match_roster, name_tokens, parse_meet_csv, read_aliases, write_aliases
from web import app

LOCKED_MSG = ("The database is busy right now, so the change was not saved. "
              "Wait a few seconds and try again.")


@app.context_processor
def inject_offline_flag():
    """Templates register (or tear down) the service worker according to the offline switch."""
    return {"offline_enabled": OFFLINE_ENABLED, "offline_prepare": OFFLINE_PREPARE,
            "offline_queue": OFFLINE_QUEUE}


def make_tabs(subjects, current, endpoint, **extra):
    return [{"name": s, "active": s == current, "url": url_for(endpoint, subject=s, **extra)} for s in subjects]


def make_section_tabs(section_names, current_section, subject, endpoint, **extra):
    if not subject or not section_names:
        return []
    return [{"name": sec, "active": sec == current_section,
             "url": url_for(endpoint, subject=subject, section=sec, **extra)} for sec in section_names]


def pick_subject(data):
    subjects = list(data.keys())
    wanted = request.args.get("subject") or request.form.get("subject")
    return subjects, (wanted if wanted in data else (subjects[0] if subjects else None))


def pick_section(sd):
    if not sd:
        return [], None, {"students": [], "dates": [], "cells": {}}
    secs_map = sd.get("sections") or {sd.get("section", "BSCS-1A"): sd}
    sec_names = sd.get("section_names") or list(secs_map.keys())
    wanted = (request.args.get("section") or request.form.get("section") or "").strip()
    matched = next((s for s in sec_names if s.lower() == wanted.lower()), None) if wanted else None
    cur = matched or (sec_names[0] if sec_names else None)
    return sec_names, cur, (secs_map[cur] if cur else sd)


def term_ctx(subject, section, period):
    """Template values for the 'Term: 1st Sem - Prelim' strip shown at the top of the page."""
    if not subject or not period:
        return {}
    ctx = {"term_label": period["label"], "term_locked": period["locked"]}
    if getattr(g, "role", None) == "teacher" and not getattr(g, "is_monitor", False):
        ctx["term_url"] = url_for("periods_page", subject=subject, section=section)
    return ctx


def pick_period(subject, section, sd):
    """The term to show: the one in ?period=, otherwise the open term already inside ``sd``.
    Returns (sd_for_that_term, period_dict, error_message)."""
    period = sd.get("period") if subject else None
    want = request.args.get("period", type=int)
    if subject and want and (not period or want != period["id"]):
        try:
            sd = load_period_data(subject, section, want)
        except ValueError as err:
            return sd, period, str(err)
        period = sd["period"]
    return sd, period, None


@app.errorhandler(FileLocked)
def handle_locked(_e):
    if request.path.startswith("/api/"):
        return jsonify(ok=False, error=LOCKED_MSG), 423
    flash(LOCKED_MSG, "err")
    return redirect(request.referrer or url_for("dashboard"))


@app.route("/offline")
def offline():
    """Public shell shown when a page navigation fails while offline.

    It carries no user or student data: the template is standalone, has no roster and no
    session values, so it is safe to cache and safe to show to anyone.
    """
    if not OFFLINE_ENABLED:
        return "Not found", 404
    return render_template("offline.html", offline_queue=OFFLINE_QUEUE)


@app.route("/api/offline_roster")
def api_offline_roster():
    """Names and enrollment ids for one section, used to prepare it on a device.

    Scoped by the existing section rules: a teacher gets only their own subject, a monitor only
    their assigned section, an admin any section (including an unowned one). Read-only and
    whitelisted - no student numbers, guardians, phone numbers, emails or addresses.
    """
    if not OFFLINE_PREPARE:
        return jsonify(ok=False, error="Offline preparation is switched off."), 404
    subject = clean_name(request.args.get("subject", ""))
    section = clean_name(request.args.get("section", "")) or None
    try:
        sd = load_period_data(subject, section)
    except ValueError:
        # Also covers "not found" and "not yours"; do not reveal which section exists.
        return jsonify(ok=False, error="That section is not available to you."), 403
    response = dict(
        ok=True,
        subject=subject,
        section=sd["section"],
        students=[{"name": s["name"], "enrollment_id": s["row"]} for s in sd["students"]],
    )
    requested_dates = request.args.getlist("date")
    if requested_dates:
        if (len(requested_dates) > 8 or len(set(requested_dates)) != len(requested_dates)
                or any((parsed := parse_iso(day)) is None or parsed.isoformat() != day
                       for day in requested_dates)):
            return jsonify(ok=False, error="That date list was not understood."), 400
        response["versions"] = get_session_versions(subject, sd["section"], requested_dates)
    return jsonify(response)


@app.route("/sw.js")
def service_worker():
    """Serve the service worker from the site root so it can control the whole site.

    A worker fetched from /static/js/ could only control that folder. This route serves the
    same file (one copy, no drift) and allows a scope of "/" via Service-Worker-Allowed.
    The offline switch turns it into a 404.
    """
    if not OFFLINE_ENABLED:
        return "Not found", 404
    resp = send_file(os.path.join(BASE_DIR, "static", "js", "sw.js"),
                     mimetype="text/javascript")
    resp.headers["Cache-Control"] = "no-cache"
    resp.headers["Service-Worker-Allowed"] = "/"
    return resp


@app.route("/")
def dashboard():
    data = load_data()
    today = date.today()
    cards = []
    unique_students = set()
    low_students = set()
    total_sections = 0
    completed_sessions_count = 0

    for name, sd in data.items():
        secs_map = sd.get("sections") or {sd.get("section", "BSCS-1A"): sd}
        for sec_name, sec_sd in secs_map.items():
            total_sections += 1
            stats = student_stats(sec_sd)
            for s in stats:
                unique_students.add(s["name"].strip().lower())
                if s["rate"] is not None and s["rate"] < LOW_RATE:
                    low_students.add(s["name"].strip().lower())

            completed_sessions_count += len(sec_sd.get("dates", []))
            rated = [s for s in stats if s["rate"] is not None]
            avg = sum(s["rate"] for s in rated) / len(rated) if rated else None
            today_counts, absent = None, []
            tcol = next((d["col"] for d in sec_sd.get("dates", []) if d["date"] == today), None)
            if tcol is not None:
                today_counts = {"p": 0, "x": 0, "l": 0, "e": 0, "r": 0}
                for s in sec_sd.get("students", []):
                    code = sec_sd.get("cells", {}).get((s["row"], tcol), "")
                    if code and code in today_counts:
                        today_counts[code] += 1
                    if code == "x":
                        absent.append(s["name"])
            watch = sorted([s for s in rated if s["rate"] < LOW_RATE], key=lambda s: s["rate"])
            period = sec_sd.get("period") or sd.get("period")
            cards.append({
                "name": name,
                "section": sec_name,
                "n_students": len(stats),
                "held": len(sec_sd.get("dates", [])),
                "avg": avg,
                "today": today_counts,
                "absent_today": absent,
                "watch": watch,
                "image_url": subject_image_url(name),
                "term_label": period["label"] if period else "",
                "term_locked": bool(period["locked"]) if period else False,
            })

    pending_rollcalls = sum(1 for c in cards if not c["today"])

    shown, _ = read_log()
    if getattr(g, "is_monitor", False):
        m_sec = (getattr(g, "monitor_sec_name", "") or "").lower()
        m_sub = (getattr(g, "monitor_sub_name", "") or "").lower()
        m_who = (getattr(g, "teacher_name", "") or "").lower()
        shown = [
            e for e in shown
            if (m_sec and f"({m_sec})" in (e.get("subject") or "").lower())
            or (m_sub and m_sec and m_sub in (e.get("subject") or "").lower() and m_sec in (e.get("subject") or "").lower())
            or (m_who and m_who in (e.get("who") or "").lower())
        ]
    recent_activity = shown[:6]

    overview = {
        "total_students": len(unique_students),
        "total_subjects": len(data),
        "total_sections": total_sections,
        "completed_sessions": completed_sessions_count,
        "pending_rollcalls": pending_rollcalls,
        "low_attendance_count": len(low_students),
    }

    return render_template(
        "dashboard.html",
        page="dashboard",
        cards=cards,
        overview=overview,
        recent_activity=recent_activity,
        low=LOW_RATE,
        today_iso=today.isoformat(),
        today_label=today.strftime("%A, %B %d, %Y").replace(" 0", " "),
    )


@app.route("/mark")
def mark():
    req_sub = request.args.get("subject", "").strip()
    if req_sub and is_subject_archived(req_sub):
        flash(f"'{req_sub}' is archived and read-only. Unarchive it first under Students & Subjects to record attendance.", "err")
        return redirect(url_for("records", subject=req_sub))
    data = load_data()
    subjects, subject = pick_subject(data)
    sec_names, section, sd = pick_section(data.get(subject))
    d = parse_iso(request.args.get("date"))          # no date unless you pick one
    today = date.today()
    extra = {"date": d.isoformat()} if d else {}
    today_url = url_for("mark", subject=subject, section=section, date=today.isoformat()) if subject else ""
    ctx = dict(page="mark", subject=subject, section=section, section_names=sec_names,
               tabs=make_tabs(subjects, subject, "mark", **extra),
               section_tabs=make_section_tabs(sec_names, section, subject, "mark", **extra),
               students=[], date_iso=d.isoformat() if d else "", recorded=False, topic="", version=0,
               today_url=today_url)
    if subject:
        col = next((x["col"] for x in sd["dates"] if x["date"] == d), None) if d else None
        topic = next((x["topic"] for x in sd["dates"] if x["date"] == d), "") if d else ""
        ctx["students"] = [{"row": s["row"], "name": s["name"],
                            "code": (sd["cells"].get((s["row"], col), "") if col else "")}
                           for s in sd["students"]]
        version = get_session_versions(subject, section, [d.isoformat()])[d.isoformat()] if d else 0
        ctx.update(recorded=col is not None, topic=topic, version=version,
                   subject_img_url=subject_image_url(subject),
                   base_url=url_for("mark", subject=subject, section=section), save_url=url_for("api_save"),
                   prev_url=url_for("mark", subject=subject, section=section, date=(d - timedelta(days=1)).isoformat()) if d else "",
                   next_url=url_for("mark", subject=subject, section=section, date=(d + timedelta(days=1)).isoformat()) if d else "",
                   date_label=d.strftime("%A, %B %d, %Y").replace(" 0", " ") if d else "")
        ctx.update(term_ctx(subject, section, sd.get("period")))
    return render_template("mark.html", **ctx)


@app.route("/api/save", methods=["POST"])
def api_save():
    body = request.get_json(silent=True) or {}
    d = parse_iso(body.get("date"))
    items = body.get("marks")
    if not d or not isinstance(items, list) or len(items) > 1000:
        return jsonify(ok=False, error="That request was not understood."), 400
    has_base_version = "base_version" in body
    base_version = body.get("base_version") if has_base_version else None
    if has_base_version and (not isinstance(base_version, int) or isinstance(base_version, bool)
                             or base_version < 0):
        return jsonify(ok=False, error="That request was not understood."), 400
    clean = [{"row": it.get("row"), "name": it.get("name"), "code": it.get("code"), "clear": bool(it.get("clear"))}
             for it in items if isinstance(it, dict)]
    new_raw = body.get("new_students")
    new_names = [str(n)[:80] for n in new_raw[:100]] if isinstance(new_raw, list) else []
    section = clean_name(str(body.get("section") or "")) or None
    try:
        res = apply_marks(str(body.get("subject", "")), d, str(body.get("topic", ""))[:120],
                          clean, new_names, section=section, base_version=base_version)
    except ValueError as err:
        return jsonify(ok=False, error=str(err)), 400
    if res.get("conflict"):
        latest = load_period_data(str(body.get("subject", "")), section)
        latest_col = next((entry["col"] for entry in latest["dates"] if entry["date"] == d), None)
        latest_topic = next((entry["topic"] for entry in latest["dates"] if entry["date"] == d), "")
        latest_marks = [{"row": student["row"], "name": student["name"],
                         "code": latest["cells"].get((student["row"], latest_col), "") if latest_col else ""}
                        for student in latest["students"]]
        return jsonify(ok=False, conflict=True, version=res["version"], topic=latest_topic,
                       marks=latest_marks,
                       error="Attendance changed since this was started. Review the differences."), 409
    subject = str(body.get("subject", ""))
    sec_tag = f" ({section})" if section else ""
    counts = {"p": 0, "x": 0, "l": 0, "e": 0, "r": 0, "": 0}
    for name, old, new in res["changes"]:
        if new in counts:
            counts[new] += 1
        elif new:
            counts["p"] += 1
    kind = {"scan": "Scan", "meet": "Meet import"}.get(body.get("source"), "Attendance")
    action = f"{kind} {'saved' if res['created'] else 'updated'}"
    detail = (f"{d.isoformat()}: Present {counts['p']} · Absent {counts['x']} · Late {counts['l']} · Excused {counts['e']} · Recited {counts['r']}"
              + (f" · Blank {counts['']}" if counts[""] else ""))
    topic = safe_text(str(body.get("topic", ""))[:120])
    if topic:
        detail += f" · Topic: {topic}"
    if res["created"]:
        absent = [n for n, o, c in res["changes"] if c == "x"]
        if absent:
            detail += " · Absent: " + short_list(absent, 15)
    else:
        diffs = [f"{n} {LETTER[o]}→{LETTER[c]}" for n, o, c in res["changes"] if o != c]
        detail += " · Changed: " + (short_list(diffs, 25) if diffs else "nothing (same as before)")
    if res["added"]:
        detail += " · New students added: " + short_list(res["added"], 15)
    log_change(action, subject + sec_tag, detail)
    return jsonify(ok=True, saved=res["saved"], version=res["version"], skipped=res["skipped"])


@app.route("/scan")
def scan():
    data = load_data()
    subjects, subject = pick_subject(data)
    sec_names, section, sd = pick_section(data.get(subject))
    return render_template(
        "scan.html", page="scan", subject=subject, section=section,
        tabs=make_tabs(subjects, subject, "scan"),
        section_tabs=make_section_tabs(sec_names, section, subject, "scan"),
        students=[{"name": s["name"], "row": s["row"]} for s in sd["students"]],
        recorded=[x["date"].isoformat() for x in sd["dates"]], today=date.today().isoformat(),
        has_key=bool(get_api_key()), provider=provider_of(get_api_key()) if get_api_key() else "",
        records_url=url_for("records", subject=subject, section=section) if subject else "",
        scan_url=url_for("api_scan"), save_url=url_for("api_save"), key_url=url_for("api_set_key"),
        max_images=MAX_IMAGES, pct=int(MEET_PRESENT_PCT * 100))


@app.route("/api/scan", methods=["POST"])
def api_scan():
    """Read photos/screenshots of an attendance record. This only READS: nothing is saved here."""
    data = load_data()
    subject = request.form.get("subject", "")
    files = [f for f in request.files.getlist("image") if f]
    if subject not in data or not files:
        return jsonify(ok=False, error="Choose a subject and at least one photo first."), 400
    if len(files) > MAX_IMAGES:
        return jsonify(ok=False, error=f"Please use at most {MAX_IMAGES} photos at a time."), 400
    images = []
    for f in files:
        raw = f.read(MAX_UPLOAD + 1)
        if not raw or len(raw) > MAX_UPLOAD:
            return jsonify(ok=False, error="One of the photos is empty or too large."), 400
        kind = image_kind(raw)
        if not kind:
            return jsonify(ok=False, error=f"'{f.filename}' is not a real JPG, PNG, WebP or GIF image."), 400
        media = {"jpeg": "image/jpeg", "png": "image/png", "webp": "image/webp", "gif": "image/gif"}[kind]
        images.append((base64.b64encode(raw).decode("ascii"), media))
    _, _, sd = pick_section(data[subject])
    roster = [s["name"] for s in sd["students"]]
    try:
        result = call_ai(images, roster)
    except AIError as err:
        return jsonify(ok=False, code=err.code, error=err.message), (400 if err.code in ("no_key", "bad_key") else 502)
    return jsonify(ok=True, result=normalize_scan(result, roster))


@app.route("/api/set_key", methods=["POST"])
def api_set_key():
    # Only the computer running the site may save the key (the site may be open to the network).
    if request.remote_addr not in ("127.0.0.1", "::1"):
        return jsonify(ok=False, error="For safety, the key can only be saved from the computer that runs the site. "
                                       "Or create a file named api_key.txt next to app.py containing the key."), 403
    key = str((request.get_json(silent=True) or {}).get("key", "")).strip().strip("\"'").strip()
    if not re.fullmatch(r"[A-Za-z0-9_.\-]{30,}", key):
        return jsonify(ok=False, error="That doesn't look like an API key. Paste only the key itself, with no spaces or quotes. "
                                       "A Claude key starts with sk-ant- and a Gemini key starts with AIza or AQ."), 400
    try:
        with open(API_KEY_FILE, "w", encoding="utf-8") as fh:
            fh.write(key)
    except OSError:
        return jsonify(ok=False, error="Could not save the key file in this folder."), 500
    return jsonify(ok=True)


@app.route("/records")
def records():
    req_sub = request.args.get("subject", "").strip()
    is_arch = is_subject_archived(req_sub) if req_sub else False
    data = load_data(include_archived=is_arch)
    subjects, subject = pick_subject(data)
    sec_names, section, sd = pick_section(data.get(subject))
    sd, period, err = pick_period(subject, section, sd)
    if err:
        flash(err, "err")
        return redirect(url_for("records", subject=subject, section=section))
    rows, dates = [], []
    if subject:
        dates = [{"label": x["date"].strftime("%b %d").replace(" 0", " "), "iso": x["date"].isoformat(),
                  "topic": x["topic"]} for x in sd["dates"]]
        for s in student_stats(sd):
            s["codes"] = [sd["cells"].get((s["row"], x["col"]), "") for x in sd["dates"]]
            rows.append(s)
    subject_is_archived = is_subject_archived(subject) if subject else False
    return render_template("records.html", page="records", subject=subject, section=section,
                           rows=rows, dates=dates, low=LOW_RATE,
                           period=period, periods=list_periods(subject, section) if subject else [],
                           editable=not (period and period["locked"]) and not subject_is_archived,
                           is_archived=subject_is_archived,
                           tabs=make_tabs(subjects, subject, "records"),
                           section_tabs=make_section_tabs(sec_names, section, subject, "records"),
                           **term_ctx(subject, section, period))


GRID_COLS = 25               # date columns in the printed grid (blank ones are left for future days)
DATES_PER_PAGE = 23         # date columns on one printed page (more days continue on the next page)
FORM_ROWS = 30              # numbered rows on the printed sheet, like the teacher's form
PRINT_MARK = {"x": "X", "r": "R", "e": "E"}   # everything else (p, l, unmarked) prints blank = present


@app.route("/print")
def print_sheet():
    """A printable copy of the attendance in the teacher's paper-form layout."""
    data = load_data()
    subjects, subject = pick_subject(data)
    if not subject:
        flash("Add a subject first.", "err")
        return redirect(url_for("dashboard"))
    sec_names, section, sd = pick_section(data[subject])
    sd, period, err = pick_period(subject, section, sd)
    if err:
        flash(err, "err")
        return redirect(url_for("records", subject=subject, section=section))
    dates, students, cells = sd["dates"], sd["students"], sd["cells"]
    # Enrollment IDs are stable within a section and keep each printed row tied to
    # its own attendance cells when the browser reorders the final print list.
    print_students = [{"key": str(s["row"]), "name": s["name"]} for s in students]
    unmarked = []
    for dd in dates:
        n = sum(1 for s in students if not cells.get((s["row"], dd["col"])))
        if n:
            unmarked.append({"label": f"{dd['date'].month}/{dd['date'].day}", "n": n})
    codes = [cells.get((s["row"], dd["col"]), "") for s in students for dd in dates]
    # Totals only count days that have at least one mark. Like the paper, a blank counts as present.
    held_dates = [dd for dd in dates if any(cells.get((s["row"], dd["col"])) for s in students)]
    skipped = [f"{dd['date'].month}/{dd['date'].day}" for dd in dates if dd not in held_dates]
    held = len(held_dates)
    totals = {}
    for s in students:
        got = [cells.get((s["row"], dd["col"]), "") for dd in held_dates]
        totals[s["row"]] = (f"{held - got.count('x') - got.count('e')}/{held}", got.count("r"))
    pages = []
    if students:
        for i in range(0, max(len(dates), 1), DATES_PER_PAGE):
            chunk = dates[i:i + DATES_PER_PAGE]
            rows = [{"n": n, "key": str(s["row"]), "name": s["name"],
                     "total": totals[s["row"]][0], "rec": totals[s["row"]][1],
                     "marks": [PRINT_MARK.get(cells.get((s["row"], d["col"]), ""), "") for d in chunk]}
                    for n, s in enumerate(students, 1)]
            for n in range(len(students) + 1, max(FORM_ROWS, len(students)) + 1):
                rows.append({"n": n, "name": "", "total": "", "rec": "", "marks": [""] * len(chunk)})
            pages.append({"rows": rows, "pad": GRID_COLS - len(chunk),
                          "cols": [{"label": f"{d['date'].month}/{d['date'].day}", "topic": d["topic"]} for d in chunk]})
    return render_template("print.html", subject=subject, section=section, subjects=subjects, pages=pages,
                           print_students=print_students, unmarked=unmarked, held=held, skipped=skipped,
                           extra_l=codes.count("l"), extra_e=codes.count("e"),
                           period_id=period["id"] if period else None,
                           term_label=period["label"] if period else "",
                           term_name=period["term"] if period else "")


@app.route("/dates/delete", methods=["POST"])
def dates_delete():
    subject = request.form.get("subject", "")
    section = request.form.get("section", "") or None
    d = parse_iso(request.form.get("date", ""))
    if not d:
        flash("That date was not understood.", "err")
        return redirect(url_for("records", subject=subject, section=section))
    try:
        ensure_db()
        backup_workbook("before_delete_date")
        marks, topic = delete_date(subject, d, section=section)
    except ValueError as err:
        flash(str(err), "err")
        return redirect(url_for("records", subject=subject, section=section))
    log_change("Date deleted", subject, f"{d.isoformat()}" + (f" ({topic})" if topic else "")
               + f" · {marks} mark(s) removed")
    flash(f"Deleted {d.strftime('%b')} {d.day} from {subject}. A backup copy was saved in the backups folder.", "ok")
    return redirect(url_for("records", subject=subject, section=section))


@app.route("/import", methods=["GET", "POST"])
def import_meet():
    data = load_data()
    subjects, subject = pick_subject(data)
    sec_names, section, sd = pick_section(data.get(subject))
    if request.method == "GET" or not subject:       # the upload form lives on the Import (scan) page
        if subject:
            return redirect(url_for("scan", subject=subject, section=section))
        return render_template("import.html", page="scan", subject=None, review=None, tabs=None)
    f = request.files.get("csv")
    raw = f.read(MAX_CSV + 1) if f and f.filename else b""
    if not raw:
        flash("Choose the Meet CSV file first.", "err")
        return redirect(url_for("scan", subject=subject, section=section))
    if len(raw) > MAX_CSV:
        flash("That file is too big to be a Meet attendance list. Please keep Meet exports under 1 MB.", "err")
        return redirect(url_for("scan", subject=subject, section=section))
    try:
        meet = parse_meet_csv(raw)
    except ValueError as err:
        flash(str(err), "err")
        return redirect(url_for("scan", subject=subject, section=section))
    roster = [s["name"] for s in sd["students"]]
    tokens = {n: name_tokens(n) for n in roster}
    aliases = read_aliases()
    mapped, unmatched = {}, []
    for name, secs in meet["people"]:
        who = match_roster(name, roster, tokens, aliases)
        if who:
            m = mapped.setdefault(who, {"meet": [], "secs": 0})
            m["meet"].append(name)
            m["secs"] += secs
        else:
            unmatched.append({"meet": name, "secs": secs})
    d = parse_iso(request.form.get("date")) or (meet["created"].date() if meet["created"] else date.today())
    col = next((x["col"] for x in sd["dates"] if x["date"] == d), None)
    students = []
    for s in sd["students"]:
        m = mapped.get(s["name"], {"meet": [], "secs": 0})
        students.append({"row": s["row"], "name": s["name"], "meet": ", ".join(m["meet"]), "secs": m["secs"],
                         "old": sd["cells"].get((s["row"], col), "") if col else ""})
    when = ""
    if meet["created"] and meet["ended"]:
        when = f"{meet['created'].strftime('%I:%M %p').lstrip('0')} to {meet['ended'].strftime('%I:%M %p').lstrip('0')}"
    review = {"subject": subject, "section": section, "date_iso": d.isoformat(), "date_label": d.strftime("%A, %B ") + str(d.day) + d.strftime(", %Y"),
              "topic": safe_text(request.form.get("topic", ""))[:120], "length": meet["length"],
              "threshold": int(meet["length"] * MEET_PRESENT_PCT), "pct": int(MEET_PRESENT_PCT * 100), "when": when,
              "students": students, "unmatched": unmatched, "existing_date": col is not None,
              "save_url": url_for("api_save"), "alias_url": url_for("api_meet_alias"),
              "records_url": url_for("records", subject=subject, section=section)}
    return render_template("import.html", page="scan", subject=subject, review=review, tabs=None)


@app.route("/api/meet_alias", methods=["POST"])
def api_meet_alias():
    body = request.get_json(silent=True) or {}
    items = body.get("aliases")
    if not isinstance(items, list) or len(items) > 200:
        return jsonify(ok=False, error="That request was not understood."), 400
    allnames = {s["name"].lower(): s["name"]
                for sd in load_data().values()
                for sec_sd in (sd.get("sections") or {"_": sd}).values()
                for s in sec_sd["students"]}
    aliases = read_aliases()
    for it in items:
        if not isinstance(it, dict):
            continue
        meet = clean_name(str(it.get("meet", ""))).lower()[:120]
        stu = allnames.get(clean_name(str(it.get("student", ""))).lower())
        if meet and stu:
            aliases[meet] = stu
    write_aliases(aliases)
    return jsonify(ok=True)


@app.route("/students")
def students():
    req_sub = request.args.get("subject", "").strip()
    is_arch = is_subject_archived(req_sub) if req_sub else False
    data = load_data(include_archived=is_arch)
    subjects, subject = pick_subject(data)
    sec_names, section, sd = pick_section(data.get(subject))
    rows = student_stats(sd) if subject else []
    subj_img = subject_image_url(subject) if subject else None
    period = sd.get("period") if sd else None
    subject_is_archived = is_subject_archived(subject) if subject else False
    return render_template("students.html", page="students", subjects=subjects, subject=subject,
                           section=section, section_names=sec_names,
                           rows=rows, low=LOW_RATE, tabs=make_tabs(subjects, subject, "students"),
                           section_tabs=make_section_tabs(sec_names, section, subject, "students"),
                           subject_img_url=subj_img, period=period,
                           is_archived=subject_is_archived,
                           archived_subjects=list_archived_subjects(),
                           semesters=SEMESTER_NAMES, terms=TERM_NAMES,
                           **term_ctx(subject, section, period))


@app.route("/students/add", methods=["POST"])
def students_add():
    names = []
    for line in request.form.get("names", "").splitlines():
        n = safe_text(line)
        if n and n.lower() not in [x.lower() for x in names]:
            names.append(n)
    subs = request.form.getlist("subjects")
    section = clean_name(request.form.get("section", "")) or None
    if not names or not subs:
        flash("Enter at least one name and tick at least one subject.", "err")
        return redirect(url_for("students", subject=subs[0] if subs else None, section=section))
    try:
        added, skipped = add_students(subs, names, section=section)
    except ValueError as err:
        flash(str(err), "err")
        return redirect(url_for("students"))
    if added:
        log_change("Students added", ", ".join(subs) + (f" ({section})" if section else ""),
                   short_list(names, 30) + (" · Already on the list: " + short_list(skipped, 10) if skipped else ""))
    msg = f"Added {added} student entr{'y' if added == 1 else 'ies'}."
    if skipped:
        msg += " Already on the list: " + ", ".join(skipped) + "."
    flash(msg, "ok")
    return redirect(url_for("students", subject=subs[0], section=section))


@app.route("/students/remove", methods=["POST"])
def students_remove():
    subject = request.form.get("subject", "")
    section = clean_name(request.form.get("section", "")) or None
    name = clean_name(request.form.get("name", ""))
    try:
        row = int(request.form.get("row", ""))
    except ValueError:
        row = None
    everywhere = request.form.get("everywhere") == "1"
    try:
        removed = remove_student(subject, row, name, everywhere, section=section)
    except ValueError as err:
        flash(str(err), "err")
        return redirect(url_for("students", subject=subject, section=section))
    if removed:
        log_change("Student removed", "All subjects" if everywhere else f"{subject} ({section or ''})", name)
    flash(f"Removed {name}." if removed else f"{name} was not found.", "ok" if removed else "err")
    return redirect(url_for("students", subject=subject, section=section))


@app.route("/students/profile", methods=["POST"])
def students_profile():
    old_name = clean_name(request.form.get("old_name", ""))
    new_name = clean_name(request.form.get("name", "")) or old_name
    student_no = request.form.get("student_no", "")
    guardian_name = request.form.get("guardian_name", "")
    guardian_phone = request.form.get("guardian_phone", "")
    email = request.form.get("email", "")
    address = request.form.get("address", "")
    subject = request.form.get("subject", "")
    section = request.form.get("section", "")
    next_page = request.form.get("next", "")
    try:
        saved_name = update_student_profile(
            old_name, new_name=new_name, student_no=student_no,
            guardian_name=guardian_name, guardian_phone=guardian_phone,
            email=email, address=address, subject=subject, section=section or None)
        log_change("Student profile updated", subject, f"{saved_name} (ID: {student_no or '—'})")
        flash(f"Saved profile for {saved_name}.", "ok")
    except ValueError as err:
        flash(str(err), "err")
        saved_name = old_name
    if next_page == "lookup":
        return redirect(url_for("lookup", q=request.form.get("q", ""), subject=subject, section=section, student=saved_name))
    return redirect(url_for("students", subject=subject, section=section))


# --------------------------------------------------------------- grades
@app.route("/grades")
def grades_page():
    req_sub = request.args.get("subject", "").strip()
    is_arch = is_subject_archived(req_sub) if req_sub else False
    data = load_data(include_archived=is_arch)
    subjects, subject = pick_subject(data)
    sec_names, section, _ = pick_section(data.get(subject))
    gb = None
    if subject:
        try:
            gb = load_grades(subject, section, request.args.get("period", type=int))
        except ValueError as err:
            flash(str(err), "err")
            return redirect(url_for("grades_page", subject=subject, section=section))
    period = gb["period"] if gb else None
    subject_is_archived = is_subject_archived(subject) if subject else False
    return render_template(
        "grades.html", page="grades", subjects=subjects, subject=subject,
        section=section, section_names=sec_names, gb=gb, period=period,
        periods=list_periods(subject, section) if subject else [],
        is_archived=subject_is_archived,
        tabs=make_tabs(subjects, subject, "grades_page"),
        section_tabs=make_section_tabs(sec_names, section, subject, "grades_page"),
        **term_ctx(subject, section, period))


@app.route("/grades/weights", methods=["POST"])
def grades_weights():
    subject = request.form.get("subject", "").strip()
    section = request.form.get("section", "").strip() or None
    try:
        save_grade_weights(
            subject, section,
            request.form.get("exam_weight"),
            request.form.get("quiz_weight"),
            request.form.get("activity_weight"),
        )
        log_change("Grade weights updated", f"{subject} ({section or ''})",
                   f"Exam {request.form.get('exam_weight')}% · Quiz {request.form.get('quiz_weight')}% · Activity {request.form.get('activity_weight')}%")
        flash("Saved grade category weights.", "ok")
    except ValueError as err:
        flash(str(err), "err")
    return redirect(url_for("grades_page", subject=subject, section=section))


@app.route("/grades/lock", methods=["POST"])
def grades_lock():
    subject = request.form.get("subject", "").strip()
    section = request.form.get("section", "").strip() or None
    lock_on = request.form.get("locked") == "1"
    try:
        set_weights_lock(subject, section, lock_on)
        log_change("Grade weights " + ("locked" if lock_on else "unlocked"), f"{subject} ({section or ''})", "")
        flash("Grade weights are now " + ("locked 🔒." if lock_on else "unlocked 🔓."), "ok")
    except ValueError as err:
        flash(str(err), "err")
    return redirect(url_for("grades_page", subject=subject, section=section))


@app.route("/grades/items/add", methods=["POST"])
def grades_item_add():
    subject = request.form.get("subject", "").strip()
    section = request.form.get("section", "").strip() or None
    category = request.form.get("category", "").strip()
    title = request.form.get("title", "").strip()
    max_score = request.form.get("max_score", "").strip()
    date_str = request.form.get("date", "").strip()
    try:
        add_grade_item(subject, section, category, title, max_score, date_str=date_str)
        log_change("Grade item added", f"{subject} ({section or ''})", f"{category.capitalize()}: {title} (max {max_score})")
        flash(f"Added {category.capitalize()} '{title}'.", "ok")
    except ValueError as err:
        flash(str(err), "err")
    return redirect(url_for("grades_page", subject=subject, section=section))


@app.route("/grades/items/delete", methods=["POST"])
def grades_item_delete():
    subject = request.form.get("subject", "").strip()
    section = request.form.get("section", "").strip() or None
    item_id = request.form.get("item_id", "").strip()
    try:
        title = delete_grade_item(subject, section, item_id)
        log_change("Grade item deleted", f"{subject} ({section or ''})", title)
        flash(f"Deleted '{title}'.", "ok")
    except ValueError as err:
        flash(str(err), "err")
    return redirect(url_for("grades_page", subject=subject, section=section))


@app.route("/grades/scores", methods=["POST"])
def grades_scores():
    subject = request.form.get("subject", "").strip()
    section = request.form.get("section", "").strip() or None
    entries = []
    for k, v in request.form.items():
        if not k.startswith("score_"):
            continue
        parts = k.split("_")
        if len(parts) != 3:
            continue
        try:
            eid, iid = int(parts[1]), int(parts[2])
        except ValueError:
            continue
        val = v.strip()
        if val == "":
            entries.append((eid, iid, None))
        else:
            try:
                entries.append((eid, iid, float(val)))
            except ValueError:
                flash(f"Invalid score '{val}'.", "err")
                return redirect(url_for("grades_page", subject=subject, section=section))
    try:
        save_grade_scores(subject, section, entries)
        log_change("Grades saved", f"{subject} ({section or ''})", f"Updated scores for {subject}")
        flash("Saved student scores.", "ok")
    except ValueError as err:
        flash(str(err), "err")
    return redirect(url_for("grades_page", subject=subject, section=section))



@app.route("/subject_image/<path:subject>")
def subject_image(subject):
    fn = get_subject_image_file(subject)
    if fn:
        return send_file(os.path.join(SUBJECT_IMG_DIR, fn))
    return "Not found", 404


@app.route("/subjects/archive", methods=["POST"])
def subjects_archive():
    name = request.form.get("subject", "").strip()
    note = request.form.get("note", "").strip()
    try:
        archive_subject(name, note)
        log_change("Subject archived", name, f"Subject marked as completed/archived. {note}" if note else "Subject marked as completed/archived")
        flash(f"Archived subject '{name}'. It is now read-only and preserved in historical records.", "ok")
    except ValueError as err:            # intentional, friendly validation message
        flash(str(err), "err")
    except Exception:                    # unexpected: log details, tell the user nothing specific
        app.logger.exception("Could not archive subject %r", name)
        flash("Something went wrong and the subject was not archived. The problem has been logged.", "err")
    return redirect(url_for("students"))


@app.route("/subjects/unarchive", methods=["POST"])
def subjects_unarchive():
    name = request.form.get("subject", "").strip()
    try:
        unarchive_subject(name)
        log_change("Subject restored", name, "Subject restored to active")
        flash(f"Restored subject '{name}' to active status.", "ok")
    except ValueError as err:            # intentional, friendly validation message
        flash(str(err), "err")
    except Exception:
        app.logger.exception("Could not unarchive subject %r", name)
        flash("Something went wrong and the subject was not restored. The problem has been logged.", "err")
    return redirect(url_for("students", subject=name))


@app.route("/subjects/delete", methods=["POST"])
def subjects_delete():
    name = request.form.get("subject", "").strip()
    try:
        delete_subject(name)
        log_change("Subject deleted", name, "Subject and records removed")
        flash(f"Deleted subject '{name}'.", "ok")
    except ValueError as err:            # intentional, friendly validation message
        flash(str(err), "err")
    except Exception:
        app.logger.exception("Could not delete subject %r", name)
        flash("Something went wrong and the subject was not deleted. The problem has been logged.", "err")
    return redirect(url_for("students"))


@app.route("/subjects/rename", methods=["POST"])
def subjects_rename():
    old_name = request.form.get("old_name", "").strip()
    new_name = clean_sheet_name(request.form.get("new_name", ""))
    subject = request.form.get("subject", "").strip()
    try:
        rename_subject(old_name, old_name, new_name)
        rename_subject_image(old_name, new_name)
        log_change("Subject renamed", old_name, f"Renamed to '{new_name}'")
        flash(f"Renamed subject '{old_name}' to '{new_name}'.", "ok")
    except ValueError as err:
        flash(str(err), "err")
    return redirect(url_for("students", subject=new_name or old_name))




@app.route("/subjects/upload_image", methods=["POST"])
def subjects_upload_image():
    subject = request.form.get("subject", "").strip()
    if not subject:
        flash("No subject selected.", "err")
        return redirect(url_for("students"))
    f = request.files.get("image")
    if not f or not f.filename:
        flash("Please select an image file to upload.", "err")
        return redirect(url_for("students", subject=subject))
    ext = os.path.splitext(f.filename)[1].lower()
    if ext not in (".jpg", ".jpeg", ".png", ".webp", ".gif"):
        flash("Supported formats: JPG, PNG, WebP, GIF.", "err")
        return redirect(url_for("students", subject=subject))
    raw = f.read(MAX_UPLOAD + 1)
    if not raw:
        flash("That image is empty.", "err")
        return redirect(url_for("students", subject=subject))
    if len(raw) > MAX_UPLOAD:
        flash("That image is too large (12 MB limit).", "err")
        return redirect(url_for("students", subject=subject))
    if not image_ok_for(raw, ext):
        flash("The file's contents do not match its extension — please upload a real JPG, PNG, WebP or GIF.", "err")
        return redirect(url_for("students", subject=subject))
    os.makedirs(SUBJECT_IMG_DIR, exist_ok=True)
    remove_subject_image(subject)
    safe = re.sub(r'[^a-zA-Z0-9_\-]', '_', clean_sheet_name(subject).lower())
    ext = {"jpeg": ".jpg", "png": ".png", "webp": ".webp", "gif": ".gif"}[image_kind(raw)]
    filename = f"{safe}_{uuid.uuid4().hex[:10]}{ext}"
    target = os.path.join(SUBJECT_IMG_DIR, filename)
    with open(target, "wb") as out:
        out.write(raw)
    log_change("Subject image uploaded", subject, f"Updated image: {filename}")
    flash(f"Custom picture updated for {subject}!", "ok")
    return redirect(url_for("students", subject=subject))


@app.route("/subjects/delete_image", methods=["POST"])
def subjects_delete_image():
    subject = request.form.get("subject", "").strip()
    remove_subject_image(subject)
    log_change("Subject image removed", subject, "Reset to default")
    flash(f"Custom picture removed for {subject}.", "ok")
    return redirect(url_for("students", subject=subject))


@app.route("/subjects/add", methods=["POST"])
def subjects_add():
    name = clean_sheet_name(request.form.get("name", ""))
    sec_name = clean_sheet_name(request.form.get("section_name", "")) or None
    if not name or name.lower() == "guide":
        flash("Please enter a different subject name.", "err")
        return redirect(url_for("students"))
    try:
        n = add_subject(name, request.form.get("copy_from", ""), section_name=sec_name)
    except ValueError as err:
        flash(str(err), "err")
        return redirect(url_for("students"))
    log_change("Subject added", name, f"Copied {n} students from {request.form.get('copy_from')}" if n else "New empty subject")
    flash(f"Created {name}" + (f" with {n} students." if n else "."), "ok")
    return redirect(url_for("students", subject=name))


@app.route("/sections/add", methods=["POST"])
def sections_add():
    subject = request.form.get("subject", "").strip()
    sec_name = clean_sheet_name(request.form.get("section", ""))
    copy_from = request.form.get("copy_from_section", "").strip() or None
    if not subject or not sec_name:
        flash("Enter a section name (e.g. BSCS-1B).", "err")
        return redirect(url_for("students", subject=subject))
    try:
        n = add_section(subject, sec_name, copy_from_section=copy_from)
        log_change("Section added", f"{subject} ({sec_name})",
                   f"Copied {n} students from {copy_from}" if n else "New empty section")
        flash(f"Added section '{sec_name}' to {subject}.", "ok")
        return redirect(url_for("students", subject=subject, section=sec_name))
    except ValueError as err:
        flash(str(err), "err")
        return redirect(url_for("students", subject=subject))


@app.route("/sections/rename", methods=["POST"])
def sections_rename():
    subject = request.form.get("subject", "").strip()
    old_name = request.form.get("old_section", "").strip()
    new_name = clean_sheet_name(request.form.get("new_section", ""))
    try:
        updated = rename_section(subject, old_name, new_name)
        log_change("Section renamed", subject, f"{old_name} → {updated}")
        flash(f"Renamed section '{old_name}' to '{updated}'.", "ok")
        return redirect(url_for("students", subject=subject, section=updated))
    except ValueError as err:
        flash(str(err), "err")
        return redirect(url_for("students", subject=subject, section=old_name))


@app.route("/sections/delete", methods=["POST"])
def sections_delete():
    subject = request.form.get("subject", "").strip()
    sec_name = request.form.get("section", "").strip()
    try:
        delete_section(subject, sec_name)
        log_change("Section deleted", f"{subject} ({sec_name})", "Section and its records removed")
        flash(f"Deleted section '{sec_name}' from {subject}.", "ok")
    except ValueError as err:
        flash(str(err), "err")
    return redirect(url_for("students", subject=subject))


@app.route("/log")
def log_page():
    shown, total = read_log()
    if getattr(g, "is_monitor", False):
        sec_name = (getattr(g, "monitor_sec_name", "") or "").lower()
        sub_name = (getattr(g, "monitor_sub_name", "") or "").lower()
        tname = (getattr(g, "teacher_name", "") or "").lower()
        filtered = []
        for e in shown:
            s_subj = (e.get("subject") or "").lower()
            s_who = (e.get("who") or "").lower()
            if (sec_name and f"({sec_name})" in s_subj) or \
               (sub_name and sec_name and sub_name in s_subj and sec_name in s_subj) or \
               (tname and tname in s_who):
                filtered.append(e)
        shown = filtered
        total = len(shown)
    backups = list_backups()
    has_xlsx = os.path.isfile(XLSX)
    return render_template("log.html", page="log", shown=shown, total=total,
                           backups=backups[:30], has_xlsx=has_xlsx)


@app.route("/backups/restore", methods=["POST"])
def backups_restore():
    if not getattr(g, "is_admin", False):
        flash("Only an admin can restore a database snapshot.", "err")
        return redirect(url_for("log_page"))
    fn = request.form.get("filename", "").strip()
    try:
        restore_backup(fn)
        log_change("Backup restored", "", f"Restored database from {fn}")
        flash(f"Restored data from snapshot '{fn}'.", "ok")
    except ValueError as err:
        flash(str(err), "err")
    return redirect(url_for("log_page"))


@app.route("/backups/reimport_excel", methods=["POST"])
def backups_reimport_excel():
    if not getattr(g, "is_admin", False):
        flash("Only an admin can re-import from Excel.", "err")
        return redirect(url_for("log_page"))
    try:
        restored = reimport_from_excel()
        if restored:
            log_change("Excel re-imported", ", ".join(restored), "Restored missing subject(s) from attendance_records.xlsx")
            flash("Restored missing subject(s) from attendance_records.xlsx: " + ", ".join(restored) + ".", "ok")
        else:
            flash("All subjects in attendance_records.xlsx are already present in the database.", "ok")
    except ValueError as err:
        flash(str(err), "err")
    return redirect(url_for("log_page"))


def human_size(n):
    return f"{n / 1024:.0f} KB" if n < 1024 * 1024 else f"{n / 1024 / 1024:.1f} MB"


@app.route("/files")
def files_page():
    exists = os.path.exists(DB_FILE)
    size = modified = ""
    if exists:
        st = os.stat(DB_FILE)
        size = human_size(st.st_size)
        modified = datetime.fromtimestamp(st.st_mtime).strftime("%b %d, %Y %I:%M %p").replace(" 0", " ")
    return render_template("files.html", page="files", xlsx_path=DB_FILE, folder=os.path.dirname(DB_FILE),
                           exists=exists, size=size, modified=modified, log_name=os.path.basename(LOG_FILE),
                           is_local=request.remote_addr in ("127.0.0.1", "::1"), open_url=url_for("api_open"))


@app.route("/api/open", methods=["POST"])
def api_open():
    """Open the folder or the file on the PC that runs the site (only when asked from that PC)."""
    if request.remote_addr not in ("127.0.0.1", "::1"):
        return jsonify(ok=False, error="This only works from the computer that runs the site."), 403
    what = (request.get_json(silent=True) or {}).get("what")
    if what not in ("folder", "file"):
        return jsonify(ok=False, error="That request was not understood."), 400
    ensure_db()
    target = os.path.dirname(DB_FILE) if what == "folder" else DB_FILE
    try:
        if sys.platform.startswith("win"):
            os.startfile(target)
        elif sys.platform == "darwin":
            subprocess.Popen(["open", target])
        else:
            subprocess.Popen(["xdg-open", target])
    except Exception:
        return jsonify(ok=False, error="Windows could not open it. Copy the path and paste it in File Explorer."), 500
    return jsonify(ok=True, message="Opened on this PC." if what == "folder" else "Opening in Excel on this PC…")


@app.route("/download")
def download():
    """Download the attendance of the CURRENT terms as a fresh Excel workbook built from the database.
    (Locked terms have their own download on the Terms page.)"""
    buf = io.BytesIO()
    build_workbook(load_data()).save(buf)
    buf.seek(0)
    return send_file(buf, as_attachment=True, download_name="attendance_records.xlsx",
                     mimetype="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")


# =====================================================================
# REST API ENDPOINTS FOR ANDROID APP & EXTERNAL INTEGRATIONS
# =====================================================================

@app.route("/api/dashboard", methods=["GET"])
def api_dashboard():
    """Academic overview metrics and active subjects for mobile dashboard."""
    data = load_data()
    today = date.today()
    cards = []
    pending_rollcalls = 0
    total_sections_count = 0
    for subject, sd in data.items():
        secs_map = sd.get("sections") or {sd.get("section", "BSCS-1A"): sd}
        for sec_name, sec_sd in secs_map.items():
            total_sections_count += 1
            today_col = next((x["col"] for x in sec_sd["dates"] if x["date"] == today), None)
            today_counts = None
            absent_today = []
            if today_col is not None:
                counts = {"p": 0, "x": 0, "l": 0, "e": 0, "r": 0}
                for s in sec_sd["students"]:
                    c = sec_sd["cells"].get((s["row"], today_col), "")
                    if c in counts:
                        counts[c] += 1
                    if c == "x":
                        absent_today.append(s["name"])
                today_counts = counts
            else:
                pending_rollcalls += 1
            held = len([dd for dd in sec_sd["dates"] if any(sec_sd["cells"].get((s["row"], dd["col"])) for s in sec_sd["students"])])
            st = student_stats(sec_sd)
            rates = [s["rate"] for s in st if s["rate"] is not None]
            avg = sum(rates) / len(rates) if rates else None
            watch = [s for s in st if s["rate"] is not None and s["rate"] < LOW_RATE]
            cards.append({
                "subject": subject,
                "section": sec_name,
                "n_students": len(sec_sd["students"]),
                "held": held,
                "avg": round(avg, 2) if avg is not None else None,
                "today_recorded": today_col is not None,
                "today_counts": today_counts,
                "absent_today": absent_today,
                "watch_count": len(watch),
                "image_url": subject_image_url(subject),
            })

    # Global overview metrics
    total_students = 0
    total_subjects = len(data)
    completed_sessions = 0
    low_attendance_count = 0
    try:
        import db as _db
        conn = _db.connect()
        total_students = conn.execute("SELECT COUNT(DISTINCT id) FROM students").fetchone()[0]
        completed_sessions = conn.execute("SELECT COUNT(*) FROM sessions").fetchone()[0]
        conn.close()
    except Exception:
        pass

    for sd in data.values():
        secs_map = sd.get("sections") or {sd.get("section", "BSCS-1A"): sd}
        for sec_sd in secs_map.values():
            for s in student_stats(sec_sd):
                if s["rate"] is not None and s["rate"] < LOW_RATE:
                    low_attendance_count += 1

    return jsonify(
        ok=True,
        today_iso=today.isoformat(),
        today_label=today.strftime("%A, %B %d, %Y"),
        overview={
            "total_students": total_students,
            "total_subjects": total_subjects,
            "total_sections": total_sections_count,
            "completed_sessions": completed_sessions,
            "pending_rollcalls": pending_rollcalls,
            "low_attendance_count": low_attendance_count,
        },
        cards=cards,
    )


@app.route("/api/subjects", methods=["GET"])
def api_subjects():
    """List all active and archived subjects with class sections."""
    data = load_data(include_archived=False)
    active = []
    for subject, sd in data.items():
        secs_map = sd.get("sections") or {sd.get("section", "BSCS-1A"): sd}
        active.append({
            "name": subject,
            "sections": list(secs_map.keys()),
            "n_students": len(sd["students"]),
            "image_url": subject_image_url(subject),
            "archived": False,
        })
    archived = list_archived_subjects()
    return jsonify(
        ok=True,
        subjects=active,
        archived_subjects=archived,
    )


@app.route("/api/mark", methods=["GET"])
def api_mark():
    """Get student roster and attendance status for a given subject, section, and date."""
    req_sub = request.args.get("subject", "").strip()
    if not req_sub:
        data = load_data()
        subjects, req_sub = pick_subject(data)
    if not req_sub:
        return jsonify(ok=False, error="No subjects configured."), 404
    if is_subject_archived(req_sub):
        return jsonify(ok=False, error=f"'{req_sub}' is archived and read-only.", archived=True), 400

    data = load_data()
    sd = data.get(req_sub)
    if not sd:
        return jsonify(ok=False, error="Subject not found."), 404
    sec_names, section, sec_sd = pick_section(sd)
    req_date = parse_iso(request.args.get("date")) or date.today()

    col = next((x["col"] for x in sec_sd["dates"] if x["date"] == req_date), None)
    topic = next((x["topic"] for x in sec_sd["dates"] if x["date"] == req_date), "")
    students = [
        {
            "row": s["row"],
            "name": s["name"],
            "code": (sec_sd["cells"].get((s["row"], col), "") if col else "") or "p",
        }
        for s in sec_sd["students"]
    ]
    return jsonify(
        ok=True,
        subject=req_sub,
        section=section,
        date_iso=req_date.isoformat(),
        date_label=req_date.strftime("%A, %B %d, %Y"),
        recorded=col is not None,
        topic=topic,
        students=students,
    )


@app.route("/api/records", methods=["GET"])
def api_records():
    """Attendance matrix sheet data for a subject and section."""
    req_sub = request.args.get("subject", "").strip()
    is_arch = is_subject_archived(req_sub) if req_sub else False
    data = load_data(include_archived=is_arch)
    subjects, subject = pick_subject(data)
    if not subject:
        return jsonify(ok=False, error="No subjects found."), 404
    sec_names, section, sd = pick_section(data.get(subject))
    sd, period, err = pick_period(subject, section, sd)
    if err:
        return jsonify(ok=False, error=err), 400

    dates = [
        {"id": x["col"], "label": x["date"].strftime("%b %d"), "iso": x["date"].isoformat(), "topic": x["topic"]}
        for x in sd["dates"]
    ]
    rows = []
    for s in student_stats(sd):
        codes = [sd["cells"].get((s["row"], x["col"]), "") for x in sd["dates"]]
        rows.append({
            "row": s["row"],
            "name": s["name"],
            "student_no": s.get("student_no", ""),
            "p": s["p"],
            "x": s["x"],
            "l": s["l"],
            "e": s["e"],
            "r": s["r"],
            "rate": s["rate"],
            "codes": codes,
        })
    return jsonify(
        ok=True,
        subject=subject,
        section=section,
        subjects=subjects,
        sections=sec_names,
        is_archived=is_arch,
        dates=dates,
        rows=rows,
    )


@app.route("/api/grades", methods=["GET"])
def api_grades():
    """Gradebook scores and Philippine equivalent calculations for a subject and section."""
    req_sub = request.args.get("subject", "").strip()
    is_arch = is_subject_archived(req_sub) if req_sub else False
    data = load_data(include_archived=is_arch)
    subjects, subject = pick_subject(data)
    if not subject:
        return jsonify(ok=False, error="No subjects found."), 404
    sec_names, section, _ = pick_section(data.get(subject))
    try:
        gb = load_grades(subject, section, request.args.get("period", type=int))
    except ValueError as err:
        return jsonify(ok=False, error=str(err)), 400

    return jsonify(
        ok=True,
        subject=subject,
        section=section,
        is_archived=is_arch,
        weights=gb["weights"],
        locked=gb["locked"],
        period=gb["period"],
        items=[
            {"id": it["id"], "category": it["category"], "label": it["label"], "title": it["title"], "max_score": it["max_score"]}
            for it in gb["items"]
        ],
        rows=[
            {
                "enrollment_id": r["enrollment_id"],
                "name": r["name"],
                "student_no": r["student_no"],
                "scores": r["scores"],
                "cat_pct": r["cat_pct"],
                "final_pct": r["final_pct"],
                "scale": r["scale"],
                "passing": r["passing"],
            }
            for r in gb["rows"]
        ],
    )


@app.route("/api/lookup", methods=["GET"])
def api_lookup():
    """Search students and return profiles, grades, and attendance rates."""
    from lookup import build_index
    data = load_data(include_archived=True)
    people, all_sections = build_index(data)
    q = clean_name(request.args.get("q", "")).lower()
    results = []
    for key, p in people.items():
        if not q or q in p["name"].lower() or q in p.get("student_no", "").lower():
            results.append({
                "name": p["name"],
                "student_no": p.get("student_no", ""),
                "guardian_name": p.get("guardian_name", ""),
                "guardian_phone": p.get("guardian_phone", ""),
                "email": p.get("email", ""),
                "sections": p.get("sections", []),
                "subjects": [
                    {
                        "subject": s["subject"],
                        "section": s["section"],
                        "rate": s["rate"],
                        "final_pct": s["grade"]["final_pct"] if s.get("grade") else None,
                        "scale": s["grade"]["scale"] if s.get("grade") else None,
                    }
                    for s in p.get("subjects", [])
                ],
            })
    return jsonify(
        ok=True,
        query=q,
        total_matches=len(results),
        results=results[:100],
    )
