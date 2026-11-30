// Foreground, one-date-at-a-time sync from an authenticated Mark page.
(function () {
  'use strict';

  var DB_NAME = 'AttendanceOffline';
  var DB_VERSION = 2;
  var MARKS_STORE = 'marks';
  var PREPARED_STORE = 'prepared';
  var root = document.getElementById('offlineSync');
  if (!root) return;

  var button = document.getElementById('offlineSyncBtn');
  var status = document.getElementById('offlineSyncStatus');
  var accountId = root.getAttribute('data-account-id') || '';
  var subject = root.getAttribute('data-subject') || '';
  var section = root.getAttribute('data-section') || '';
  var saveUrl = root.getAttribute('data-save-endpoint') || '/api/save';
  var syncing = false;

  function openDb() {
    return new Promise(function (resolve, reject) {
      var request = indexedDB.open(DB_NAME, DB_VERSION);
      request.onsuccess = function () { resolve(request.result); };
      request.onerror = function () { reject(request.error || new Error('Could not open offline marks.')); };
      request.onblocked = function () { reject(new Error('Close other Attendance tabs and reload this page.')); };
    });
  }

  function readAll(storeName) {
    return openDb().then(function (db) {
      return new Promise(function (resolve, reject) {
        if (!db.objectStoreNames.contains(storeName)) { db.close(); resolve([]); return; }
        var tx = db.transaction(storeName, 'readonly');
        var request = tx.objectStore(storeName).getAll();
        var values = [];
        request.onsuccess = function () { values = request.result || []; };
        request.onerror = function () { db.close(); reject(request.error); };
        tx.oncomplete = function () { db.close(); resolve(values); };
        tx.onerror = function () { db.close(); reject(tx.error); };
      });
    });
  }

  function mutateStores(storeNames, work) {
    return openDb().then(function (db) {
      return new Promise(function (resolve, reject) {
        var tx = db.transaction(storeNames, 'readwrite');
        work(tx);
        tx.oncomplete = function () { db.close(); resolve(); };
        tx.onerror = function () { db.close(); reject(tx.error); };
        tx.onabort = function () { db.close(); reject(tx.error || new Error('Offline queue was not updated.')); };
      });
    });
  }

  function pendingMarks(all) {
    return (all || []).filter(function (mark) {
      return mark.accountId === accountId && mark.subject === subject && mark.section === section;
    });
  }

  function setStatus(text) { status.textContent = text; }

  function refresh(keepMessage) {
    return readAll(MARKS_STORE).then(function (all) {
      var queue = pendingMarks(all);
      if (!keepMessage) {
        if (!queue.length) setStatus('No saved marks are waiting to be sent.');
        else setStatus('Choose Send saved marks to send the oldest date that is ready.');
      }
      button.disabled = syncing || !navigator.onLine || !queue.some(function (mark) {
        return mark.syncState !== 'needs_review' && mark.syncState !== 'conflict';
      });
      return queue;
    }).catch(function (err) {
      setStatus(err && err.message ? err.message : 'Could not read offline marks.');
      button.disabled = true;
      return [];
    });
  }

  function updatePreparedVersion(day, version, records) {
    return readAll(PREPARED_STORE).then(function (preparedRows) {
      var prepared = (preparedRows || []).find(function (row) {
        return row.id === 'prepared' && row.accountId === accountId &&
          row.subject === subject && row.section === section;
      });
      if (!prepared) return;
      prepared.versions = prepared.versions || {};
      prepared.versions[day] = version;
      return mutateStores([PREPARED_STORE, MARKS_STORE], function (tx) {
        tx.objectStore(PREPARED_STORE).put(prepared);
        if (records) {
          var markStore = tx.objectStore(MARKS_STORE);
          records.forEach(function (mark) {
            mark.syncState = 'needs_review';
            mark.skippedNames = records.skippedNames || [];
            markStore.put(mark);
          });
        }
      });
    });
  }

  function resolveDate(records, skippedNames, version) {
    var day = records[0].date;
    if (skippedNames.length) {
      records.skippedNames = skippedNames;
      return updatePreparedVersion(day, version, records).then(function () {
        setStatus('Some names were not saved: ' + skippedNames.join(', ') +
          '. These marks stay on this device. Check the current section roster before sending this date again.');
      });
    }
    return updatePreparedVersion(day, version).then(function () {
      return mutateStores([MARKS_STORE], function (tx) {
        var store = tx.objectStore(MARKS_STORE);
        records.forEach(function (mark) { store.delete(mark.key); });
      });
    }).then(function () {
      setStatus('Marks for ' + day + ' were sent to school records.');
      if (typeof window.dispatchEvent === 'function' && typeof CustomEvent === 'function') {
        window.dispatchEvent(new CustomEvent('attendance-offline-date-sent', { detail: { date: day } }));
      }
    });
  }

  function failDate(records, state, message) {
    return mutateStores([MARKS_STORE], function (tx) {
      var store = tx.objectStore(MARKS_STORE);
      records.forEach(function (mark) { mark.syncState = state; store.put(mark); });
    }).then(function () { setStatus(message); });
  }

  function chooseOldestDate(queue) {
    var eligible = queue.filter(function (mark) {
      return mark.syncState !== 'needs_review' && mark.syncState !== 'conflict';
    });
    eligible.sort(function (a, b) {
      return a.date.localeCompare(b.date) || Number(a.queuedAt || a.updatedAt) - Number(b.queuedAt || b.updatedAt);
    });
    return eligible.length ? eligible[0].date : null;
  }

  function syncOneDate() {
    if (syncing) return;
    if (!navigator.onLine) { setStatus('No signal. These marks are still on this device.'); return; }
    syncing = true;
    button.disabled = true;
    readAll(MARKS_STORE).then(function (all) {
      var queue = pendingMarks(all);
      var day = chooseOldestDate(queue);
      if (!day) { setStatus(queue.length ? 'These dates cannot be sent yet. Read each date message below for what to do next.' : 'No saved marks are waiting to be sent.'); return; }
      var records = queue.filter(function (mark) { return mark.date === day && mark.syncState !== 'needs_review'; });
      var baseVersion = records[0].base_version;
      if (!Number.isInteger(baseVersion) || records.some(function (mark) { return mark.base_version !== baseVersion; })) {
        return failDate(records, 'needs_review', 'We could not check whether school records changed for this date. These marks are still on this device. Ask an administrator to review this date.');
      }
      var queuedAt = Math.min.apply(null, records.map(function (mark) { return Number(mark.queuedAt || mark.updatedAt); }));
      var payload = {
        subject: subject,
        section: section,
        date: day,
        topic: '',
        marks: records.map(function (mark) {
          return {
            row: mark.enrollment_id,
            name: mark.name,
            code: mark.code,
            clear: !mark.code,
          };
        }),
        base_version: baseVersion,
        clientId: records[0].clientId || '',
        queuedAt: queuedAt,
      };
      setStatus('Sending marks for ' + day + '…');
      return fetch(saveUrl, {
        method: 'POST',
        headers: window.eclaroCsrfHeaders({ 'Content-Type': 'application/json', 'Accept': 'application/json' }),
        body: JSON.stringify(payload),
      }).then(function (response) {
        return response.json().catch(function () { return {}; }).then(function (data) {
          if (response.status === 401 || response.status === 403) {
            return failDate(records, 'needs_sign_in', 'Your sign-in ended before these marks were sent. They are still on this device. Sign in again, then choose Send saved marks.');
          }
          if (response.status === 409) {
            return failDate(records, 'conflict', 'School records for this date changed after these marks were made. An earlier save from this device may already have arrived. Keep these marks on this device and ask an administrator to compare this date before deciding what to save.');
          }
          if (!response.ok || !data.ok) {
            return failDate(records, 'rejected', 'School records did not accept these marks. They are still on this device. Open this date in Mark and check the message before trying again.');
          }
          return resolveDate(records, Array.isArray(data.skipped) ? data.skipped : [], data.version);
        });
      }).catch(function () {
        return failDate(records, 'network_error', 'Could not reach school records. These marks are still on this device. Connect, then choose Send saved marks.');
      });
    }).catch(function (err) {
      setStatus(err && err.message ? err.message : 'Could not read offline marks.');
    }).then(function () {
      syncing = false;
      if (typeof window.dispatchEvent === 'function' && typeof Event === 'function') {
        window.dispatchEvent(new Event('attendance-offline-marks-changed'));
      }
      return refresh(true);
    });
  }

  button.addEventListener('click', syncOneDate);
  window.addEventListener('online', refresh);
  window.addEventListener('offline', refresh);
  refresh();
})();
