// Public offline shell. The roster and marks stay in IndexedDB; this file makes no requests.
(function () {
  'use strict';

  var DB_NAME = 'AttendanceOffline';
  var DB_VERSION = 2;
  var PREPARED_STORE = 'prepared';
  var MARKS_STORE = 'marks';
  var LOGOUT_EVENT = 'attendance-offline-logout';
  var DAY_MS = 24 * 60 * 60 * 1000;
  var root = document.getElementById('offlineApp');
  if (!root) return;

  var loading = document.getElementById('offlineLoading');
  var empty = document.getElementById('offlineEmpty');
  var section = document.getElementById('preparedSection');
  var error = document.getElementById('offlineError');
  var subjectEl = document.getElementById('preparedSubject');
  var sectionEl = document.getElementById('preparedSectionName');
  var classDateEl = document.getElementById('classDate');
  var preparedDateEl = document.getElementById('preparedDate');
  var expiredNotice = document.getElementById('expiredNotice');
  var legacyDraftNotice = document.getElementById('legacyDraftNotice');
  var studentList = document.getElementById('studentList');
  var marksStatus = document.getElementById('marksStatus');

  function localDate(date) {
    return date.getFullYear() + '-' + String(date.getMonth() + 1).padStart(2, '0') + '-' +
      String(date.getDate()).padStart(2, '0');
  }

  function openDb() {
    return new Promise(function (resolve, reject) {
      var request;
      try { request = indexedDB.open(DB_NAME, DB_VERSION); }
      catch (err) { reject(err); return; }
      request.onupgradeneeded = function (event) {
        var db = event.target.result;
        if (!db.objectStoreNames.contains(PREPARED_STORE)) {
          db.createObjectStore(PREPARED_STORE, { keyPath: 'id' });
        }
        if (!db.objectStoreNames.contains(MARKS_STORE)) {
          db.createObjectStore(MARKS_STORE, { keyPath: 'key' });
        }
      };
      request.onsuccess = function () { resolve(request.result); };
      request.onerror = function () { reject(request.error || new Error('Could not open local attendance storage.')); };
      request.onblocked = function () { reject(new Error('Close another Attendance tab and reload this page.')); };
    });
  }

  function readStore(storeName, key) {
    return openDb().then(function (db) {
      return new Promise(function (resolve, reject) {
        if (!db.objectStoreNames.contains(storeName)) {
          db.close();
          resolve(undefined);
          return;
        }
        var tx = db.transaction(storeName, 'readonly');
        var store = tx.objectStore(storeName);
        var request = key === undefined ? store.getAll() : store.get(key);
        var value;
        request.onsuccess = function () { value = request.result; };
        request.onerror = function () { reject(request.error); };
        tx.oncomplete = function () { db.close(); resolve(value); };
        tx.onerror = function () { db.close(); reject(tx.error); };
        tx.onabort = function () { db.close(); reject(tx.error || new Error('Local storage read was interrupted.')); };
      });
    });
  }

  function writeMark(record) {
    return openDb().then(function (db) {
      return new Promise(function (resolve, reject) {
        var tx = db.transaction(MARKS_STORE, 'readwrite');
        tx.objectStore(MARKS_STORE).put(record);
        tx.oncomplete = function () { db.close(); resolve(); };
        tx.onerror = function () { db.close(); reject(tx.error); };
        tx.onabort = function () { db.close(); reject(tx.error || new Error('The mark was not saved.')); };
      });
    });
  }

  function deleteMark(key) {
    return openDb().then(function (db) {
      return new Promise(function (resolve, reject) {
        var tx = db.transaction(MARKS_STORE, 'readwrite');
        tx.objectStore(MARKS_STORE).delete(key);
        tx.oncomplete = function () { db.close(); resolve(); };
        tx.onerror = function () { db.close(); reject(tx.error); };
        tx.onabort = function () { db.close(); reject(tx.error || new Error('The mark was not cleared.')); };
      });
    });
  }

  function markKey(record, date, student) {
    return JSON.stringify([record.accountId, record.subject, record.section, date, student.enrollment_id]);
  }

  function legacyDraftKey(record, date) {
    return 'attendance_draft_' + record.subject + '_' + record.section + '_' + date;
  }

  function hasLegacyDraft(record, date) {
    try {
      return !!localStorage.getItem(legacyDraftKey(record, date));
    } catch (err) {
      return false;
    }
  }

  function setViewState(state) {
    loading.hidden = state !== 'loading';
    empty.hidden = state !== 'empty';
    section.hidden = state !== 'ready';
    error.hidden = state !== 'error';
  }

  function makeStatusSelect(student, key, current, readOnly) {
    var row = document.createElement('li');
    row.className = 'student-row';
    var name = document.createElement('span');
    name.className = 'student-name';
    name.textContent = student.name;
    var select = document.createElement('select');
    select.setAttribute('aria-label', 'Attendance status for ' + student.name);
    select.disabled = readOnly;
    [
      ['', 'Choose status'], ['p', 'Present'], ['x', 'Absent'], ['l', 'Late'],
      ['e', 'Excused'], ['r', 'Recited'],
    ].forEach(function (item) {
      var option = document.createElement('option');
      option.value = item[0];
      option.textContent = item[1];
      select.appendChild(option);
    });
    select.value = current ? current.code : '';
    select.addEventListener('change', function () {
      var next = select.value;
      select.disabled = true;
      if (!next) {
        deleteMark(key).then(refreshMarks).catch(showError).then(function () { select.disabled = false; });
        return;
      }
      writeMark({
        key: key,
        accountId: prepared.accountId,
        subject: prepared.subject,
        section: prepared.section,
        date: today,
        enrollment_id: student.enrollment_id,
        name: student.name,
        code: next,
        base_version: current && Number.isInteger(current.base_version)
          ? current.base_version : prepared.versions && prepared.versions[today],
        clientId: prepared.clientId,
        queuedAt: current && current.queuedAt ? current.queuedAt : Date.now(),
        updatedAt: Date.now(),
      }).then(refreshMarks).catch(showError).then(function () { select.disabled = readOnly; });
    });
    row.appendChild(name);
    row.appendChild(select);
    return row;
  }

  var prepared;
  var today;
  var dayRecords = [];

  function showError(err) {
    error.textContent = err && err.message ? err.message : 'Local attendance could not be saved.';
    setViewState('error');
  }

  function refreshMarks() {
    return readStore(MARKS_STORE).then(function (all) {
      dayRecords = (all || []).filter(function (mark) {
        return mark.accountId === prepared.accountId && mark.subject === prepared.subject &&
          mark.section === prepared.section && mark.date === today;
      });
      var count = dayRecords.filter(function (mark) { return !!mark.code; }).length;
      marksStatus.textContent = count + (count === 1 ? ' mark' : ' marks') + ' saved on this device today.';
      if (typeof window.dispatchEvent === 'function' && typeof Event === 'function') {
        window.dispatchEvent(new Event('attendance-offline-marks-changed'));
      }
      return dayRecords;
    });
  }

  function load() {
    setViewState('loading');
    error.textContent = '';
    readStore(PREPARED_STORE, 'prepared').then(function (record) {
      if (!record || !Array.isArray(record.students)) {
        prepared = null;
        setViewState('empty');
        return;
      }
      prepared = record;
      today = localDate(new Date());
      var expired = !Number.isFinite(Number(record.expiresAt)) || Date.now() >= Number(record.expiresAt);
      var legacyDraft = hasLegacyDraft(record, today);
      subjectEl.textContent = record.subject;
      sectionEl.textContent = record.section;
      classDateEl.dateTime = today;
      classDateEl.textContent = new Date().toLocaleDateString(undefined, {
        year: 'numeric', month: 'long', day: 'numeric',
      });
      preparedDateEl.dateTime = new Date(Number(record.preparedAt)).toISOString();
      preparedDateEl.textContent = new Date(Number(record.preparedAt)).toLocaleString();
      expiredNotice.hidden = !expired;
      expiredNotice.textContent = expired
        ? 'This section was made ready more than seven days ago. You can view saved marks, but cannot add or change them. Connect and get this section ready again to continue marking.'
        : '';
      legacyDraftNotice.hidden = !legacyDraft;
      legacyDraftNotice.textContent = legacyDraft
        ? 'Attendance for this date is already saved from the Mark page. To avoid keeping two copies, reconnect and review that attendance on the Mark page before making changes.'
        : '';
      return refreshMarks().then(function () {
        studentList.replaceChildren();
        record.students.forEach(function (student) {
          var key = markKey(record, today, student);
          var current = dayRecords.find(function (mark) { return mark.key === key; });
          studentList.appendChild(makeStatusSelect(student, key, current, expired || legacyDraft));
        });
        setViewState('ready');
      });
    }).catch(showError);
  }

  if ('BroadcastChannel' in window) {
    try {
      var channel = new BroadcastChannel(LOGOUT_EVENT);
      channel.onmessage = function (event) { if (event.data === 'clear') load(); };
    } catch (err) {}
  }
  window.addEventListener('storage', function (event) {
    if ((event.key === LOGOUT_EVENT && event.newValue) ||
        (prepared && event.key === legacyDraftKey(prepared, today))) load();
  });
  load();
})();
