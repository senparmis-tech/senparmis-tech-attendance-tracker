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
      var pending = queue.filter(function (mark) {
        return mark.syncState !== 'needs_review' && mark.syncState !== 'conflict';
      });
      var reviewCount = queue.length - pending.length;
      if (!keepMessage) {
        if (!queue.length) setStatus('No offline marks are waiting to sync.');
        else setStatus(queue.length + ' offline mark' + (queue.length === 1 ? '' : 's') +
          ' on this device' + (reviewCount ? ' · ' + reviewCount + ' need review' : '') + '.');
      }
      button.disabled = syncing || !navigator.onLine || !pending.length;
      if (!keepMessage && !navigator.onLine && queue.length) setStatus(queue.length + ' offline mark' +
        (queue.length === 1 ? '' : 's') + ' waiting. Connect to sync.');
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
        setStatus('Not all names were saved: ' + skippedNames.join(', ') +
          '. This date stays on this device and needs review.');
      });
    }
    return updatePreparedVersion(day, version).then(function () {
      return mutateStores([MARKS_STORE], function (tx) {
        var store = tx.objectStore(MARKS_STORE);
        records.forEach(function (mark) { store.delete(mark.key); });
      });
    }).then(function () {
      setStatus('Saved ' + day + ' to the server.');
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
    if (!navigator.onLine) { setStatus('Connect to the internet before syncing.'); return; }
    syncing = true;
    button.disabled = true;
    readAll(MARKS_STORE).then(function (all) {
      var queue = pendingMarks(all);
      var day = chooseOldestDate(queue);
      if (!day) { setStatus(queue.length ? 'All remaining marks need review.' : 'No offline marks are waiting to sync.'); return; }
      var records = queue.filter(function (mark) { return mark.date === day && mark.syncState !== 'needs_review'; });
      var baseVersion = records[0].base_version;
      if (!Number.isInteger(baseVersion) || records.some(function (mark) { return mark.base_version !== baseVersion; })) {
        return failDate(records, 'needs_review', 'This date has no consistent saved server version. Its marks were kept for review.');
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
      setStatus('Syncing ' + day + '…');
      return fetch(saveUrl, {
        method: 'POST',
        headers: window.eclaroCsrfHeaders({ 'Content-Type': 'application/json', 'Accept': 'application/json' }),
        body: JSON.stringify(payload),
      }).then(function (response) {
        return response.json().catch(function () { return {}; }).then(function (data) {
          if (response.status === 401 || response.status === 403) {
            return failDate(records, 'needs_sign_in', 'Sign in again before syncing. These marks are still on this device.');
          }
          if (response.status === 409) {
            return failDate(records, 'conflict', 'This date’s server version changed since this device started marking. An earlier save from this device may already have reached the server. The queued marks are still on this device; conflict review is not available yet.');
          }
          if (!response.ok || !data.ok) {
            return failDate(records, 'rejected', data.error || 'The server rejected this date. Its marks were kept.');
          }
          return resolveDate(records, Array.isArray(data.skipped) ? data.skipped : [], data.version);
        });
      }).catch(function () {
        return failDate(records, 'network_error', 'Could not reach the server. This date and later marks are still on this device.');
      });
    }).catch(function (err) {
      setStatus(err && err.message ? err.message : 'Could not read offline marks.');
    }).then(function () {
      syncing = false;
      return refresh(true);
    });
  }

  button.addEventListener('click', syncOneDate);
  window.addEventListener('online', refresh);
  window.addEventListener('offline', refresh);
  refresh();
})();
