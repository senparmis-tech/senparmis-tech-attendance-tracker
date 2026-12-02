// Make a section ready for marking when there is no signal (plan step 5).
//
// Fetches the current section's names once while online and keeps them on this device in
// IndexedDB only. Roster data never goes to localStorage or the service-worker cache, and it never
// renders the roster into the page: the status line shows a count, not names. Only names and
// enrollment ids are stored, as the plan allows.
(function () {
  var DB_NAME = 'AttendanceOffline';
  var DB_VERSION = 2;
  var STORE = 'prepared';
  var MARKS_STORE = 'marks';
  var RECORD_ID = 'prepared';
  var LOGOUT_EVENT = 'attendance-offline-logout';

  function clearPreparedRecord() {
    return new Promise(function (resolve, reject) {
      var request = indexedDB.open(DB_NAME, DB_VERSION);
      request.onupgradeneeded = function (event) {
        var db = event.target.result;
        if (!db.objectStoreNames.contains(STORE)) db.createObjectStore(STORE, { keyPath: 'id' });
        if (!db.objectStoreNames.contains(MARKS_STORE)) db.createObjectStore(MARKS_STORE, { keyPath: 'key' });
      };
      request.onsuccess = function () {
        var db = request.result;
        var tx = db.transaction(STORE, 'readwrite');
        tx.objectStore(STORE).delete(RECORD_ID);
        tx.oncomplete = function () { db.close(); resolve(); };
        tx.onerror = function () { db.close(); reject(tx.error); };
      };
      request.onerror = function () { reject(request.error); };
    });
  }

  function announceLogout() {
    try {
      if ('BroadcastChannel' in window) {
        var channel = new BroadcastChannel(LOGOUT_EVENT);
        channel.postMessage('clear');
        channel.close();
      }
    } catch (e) {}
    try { localStorage.setItem(LOGOUT_EVENT, String(Date.now())); } catch (e) {}
  }

  window.clearPreparedOffline = function () {
    return clearPreparedRecord().then(announceLogout);
  };

  if (window.BroadcastChannel) {
    try {
      var logoutChannel = new BroadcastChannel(LOGOUT_EVENT);
      logoutChannel.onmessage = function (event) {
        if (event.data === 'clear') clearPreparedRecord();
      };
    } catch (e) {}
  }
  window.addEventListener('storage', function (event) {
    if (event.key === LOGOUT_EVENT && event.newValue) clearPreparedRecord();
  });

  var root = document.getElementById('offlinePrepare');
  if (!root) return;

  var btn = document.getElementById('offlinePrepareBtn');
  var statusEl = document.getElementById('offlinePrepareStatus');
  var removeBtn = document.getElementById('offlinePrepareRemove');

  var accountId = root.getAttribute('data-account-id') || '';
  var subject = root.getAttribute('data-subject') || '';
  var section = root.getAttribute('data-section') || '';
  var endpoint = root.getAttribute('data-endpoint');

  var TTL_MS = 7 * 24 * 60 * 60 * 1000;

  function localDate(date) {
    return date.getFullYear() + '-' + String(date.getMonth() + 1).padStart(2, '0') + '-' +
      String(date.getDate()).padStart(2, '0');
  }

  function offlineWindowDates(now) {
    var dates = [];
    for (var offset = 0; offset <= 7; offset++) {
      var day = new Date(now.getFullYear(), now.getMonth(), now.getDate() - offset);
      dates.push(localDate(day));
    }
    return dates;
  }

  function openDb() {
    return new Promise(function (resolve, reject) {
      var request = indexedDB.open(DB_NAME, DB_VERSION);
      request.onupgradeneeded = function (event) {
        var db = event.target.result;
        if (!db.objectStoreNames.contains(STORE)) {
          db.createObjectStore(STORE, { keyPath: 'id' });
        }
        if (!db.objectStoreNames.contains(MARKS_STORE)) {
          db.createObjectStore(MARKS_STORE, { keyPath: 'key' });
        }
      };
      request.onsuccess = function () { resolve(request.result); };
      request.onerror = function () { reject(request.error); };
    });
  }

  function withStore(mode, work) {
    return openDb().then(function (db) {
      return new Promise(function (resolve, reject) {
        var tx = db.transaction(STORE, mode);
        var store = tx.objectStore(STORE);
        var request = work(store);
        tx.oncomplete = function () { resolve(request ? request.result : undefined); };
        tx.onerror = function () { reject(tx.error); };
      });
    });
  }

  function getPrepared() {
    return withStore('readonly', function (store) { return store.get(RECORD_ID); });
  }

  function savePrepared(record) {
    return withStore('readwrite', function (store) { return store.put(record); });
  }

  function clearPrepared() {
    return withStore('readwrite', function (store) { return store.delete(RECORD_ID); });
  }

  function pendingDraftCount() {
    var count = 0;
    try {
      for (var i = 0; i < localStorage.length; i++) {
        var key = localStorage.key(i);
        if (key && key.indexOf('attendance_draft_') === 0) count++;
      }
    } catch (e) {}
    return count;
  }

  function setStatus(text) {
    if (statusEl) statusEl.textContent = text;
  }

  function describe(record) {
    var daysLeft = Math.max(0, Math.ceil((record.expiresAt - Date.now()) / 86400000));
    return 'This section is ready for no signal · ' + record.students.length + ' students · available for ' +
      daysLeft + (daysLeft === 1 ? ' day' : ' days');
  }

  function refresh() {
    return getPrepared().then(function (record) {
      var current = record && record.subject === subject && record.section === section &&
        record.accountId === accountId;
      if (current) {
        setStatus(describe(record));
        if (removeBtn) removeBtn.style.display = '';
        return;
      }
      if (removeBtn) removeBtn.style.display = 'none';
      if (!record) {
        setStatus('This section is not ready for no signal.');
      } else if (record.accountId !== accountId) {
        setStatus('A different account has a section ready on this device. Remove it before preparing this section.');
      } else {
        setStatus('Another section is ready on this device (' + record.subject + ' · ' +
          record.section + ').');
      }
    }).catch(function () {
      setStatus('This browser cannot save a section for no signal.');
    });
  }

  function prepare() {
    if (!navigator.onLine) {
      setStatus('Connect to the internet to get this section ready.');
      return;
    }
    btn.disabled = true;
    getPrepared().then(function (existing) {
      var replacingAnother = existing && (existing.subject !== subject || existing.section !== section);
      if (replacingAnother) {
        var label = existing.subject + ' · ' + existing.section;
        var drafts = pendingDraftCount();
        var warning = drafts ? '\n\n' + drafts + ' attendance record' +
          (drafts === 1 ? ' is' : 's are') + ' saved on this device. Replacing the section will not send or delete those records.' : '';
        if (!window.confirm('Shared device warning: student names are stored on this device and may be seen by anyone using it. Remove this section before sharing the device.\n\nReplace the section ready on this device (' + label + ') with ' + subject + ' · ' + section + '?' + warning)) {
          return null;
        }
      }
      var dates = offlineWindowDates(new Date());
      var url = endpoint + '?subject=' + encodeURIComponent(subject) +
        '&section=' + encodeURIComponent(section) + dates.map(function (day) {
          return '&date=' + encodeURIComponent(day);
        }).join('');
      return fetch(url, { headers: { 'Accept': 'application/json' } })
        .then(function (response) {
          return response.json().catch(function () { return {}; }).then(function (data) {
            if (!response.ok || !data.ok) {
              if (response.status === 401 || response.status === 403) {
                return clearPreparedRecord().then(function () {
                  throw new Error('Your session ended. The prepared section was removed; sign in again.');
                });
              }
              throw new Error(data.error || 'Could not prepare this section.');
            }
            if (!data.versions || dates.some(function (day) {
              return !Number.isInteger(data.versions[day]) || data.versions[day] < 0;
            })) {
              throw new Error('Could not read server versions for all eight offline dates. No section was prepared.');
            }
            var now = Date.now();
            return savePrepared({
              id: RECORD_ID,
              accountId: accountId,
              subject: data.subject,
              section: data.section,
              students: data.students,      // names + enrollment ids only
              versions: data.versions,
              clientId: now.toString(36) + '-' + Math.random().toString(36).slice(2),
              preparedAt: now,
              expiresAt: now + TTL_MS
            });
          });
        });
    }).then(function (saved) {
      if (saved === null) return;           // replaced cancelled
      return refresh();
    }).catch(function (error) {
      setStatus(error && error.message ? error.message : 'Could not prepare this section.');
    }).then(function () {
      btn.disabled = false;
    });
  }

  btn.addEventListener('click', prepare);
  if (removeBtn) {
    removeBtn.addEventListener('click', function () {
      clearPrepared().then(refresh);
    });
  }
  window.addEventListener('online', refresh);
  window.addEventListener('offline', refresh);
  function checkSession() {
    fetch('/api/me', { headers: { 'Accept': 'application/json' } }).then(function (response) {
      if (response.status === 401 || response.status === 403) return clearPreparedRecord();
    }).catch(function () {});
  }
  window.addEventListener('focus', checkSession);
  window.setInterval(checkSession, 60000);
  refresh();
})();
