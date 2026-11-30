// Resolve locally stored offline marks before ending the authenticated session.
(function () {
  'use strict';

  var DB_NAME = 'AttendanceOffline';
  var DB_VERSION = 2;
  var MARKS_STORE = 'marks';
  var root = document.getElementById('offlineLogout');
  if (!root) return;

  var accountId = root.getAttribute('data-account-id') || '';
  var loading = document.getElementById('logoutLoading');
  var choices = document.getElementById('logoutChoices');
  var countEl = document.getElementById('logoutCount');
  var message = document.getElementById('logoutMessage');
  var error = document.getElementById('logoutError');
  var form = document.getElementById('logoutForm');
  var syncButton = document.getElementById('logoutSync');
  var exportButton = document.getElementById('logoutExport');
  var discardButton = document.getElementById('logoutDiscard');
  var marks = [];

  function openDb() {
    return new Promise(function (resolve, reject) {
      var request;
      try { request = indexedDB.open(DB_NAME, DB_VERSION); }
      catch (err) { reject(err); return; }
      request.onupgradeneeded = function (event) {
        var db = event.target.result;
        if (!db.objectStoreNames.contains('prepared')) db.createObjectStore('prepared', { keyPath: 'id' });
        if (!db.objectStoreNames.contains(MARKS_STORE)) db.createObjectStore(MARKS_STORE, { keyPath: 'key' });
      };
      request.onsuccess = function () { resolve(request.result); };
      request.onerror = function () { reject(request.error || new Error('Could not read offline attendance on this device.')); };
      request.onblocked = function () { reject(new Error('Close other Attendance tabs, then reload this page.')); };
    });
  }

  function readAccountMarks() {
    return openDb().then(function (db) {
      return new Promise(function (resolve, reject) {
        if (!db.objectStoreNames.contains(MARKS_STORE)) { db.close(); resolve([]); return; }
        var tx = db.transaction(MARKS_STORE, 'readonly');
        var request = tx.objectStore(MARKS_STORE).getAll();
        var found = [];
        request.onsuccess = function () {
          found = (request.result || []).filter(function (mark) {
            return mark.accountId === accountId;
          });
        };
        request.onerror = function () { db.close(); reject(request.error); };
        tx.oncomplete = function () { db.close(); resolve(found); };
        tx.onerror = function () { db.close(); reject(tx.error); };
        tx.onabort = function () { db.close(); reject(tx.error || new Error('Offline marks could not be read.')); };
      });
    });
  }

  function clearAccountMarks() {
    return openDb().then(function (db) {
      return new Promise(function (resolve, reject) {
        if (!db.objectStoreNames.contains(MARKS_STORE)) { db.close(); resolve(); return; }
        var tx = db.transaction(MARKS_STORE, 'readwrite');
        var store = tx.objectStore(MARKS_STORE);
        var request = store.getAll();
        request.onsuccess = function () {
          (request.result || []).forEach(function (mark) {
            if (mark.accountId === accountId) store.delete(mark.key);
          });
        };
        request.onerror = function () { db.close(); reject(request.error); };
        tx.oncomplete = function () { db.close(); resolve(); };
        tx.onerror = function () { db.close(); reject(tx.error); };
        tx.onabort = function () { db.close(); reject(tx.error || new Error('Offline marks were not cleared.')); };
      });
    });
  }

  function reportError(err) {
    error.textContent = err && err.message ? err.message : 'The marks were kept. Try again before signing out.';
    error.hidden = false;
  }

  function finishSignOut() {
    window.clearPreparedOffline().then(function () {
      form.submit();
    }).catch(reportError);
  }

  function downloadExport() {
    try {
      var blob = new Blob([JSON.stringify({ exportedAt: new Date().toISOString(), marks: marks }, null, 2)],
        { type: 'application/json' });
      var url = URL.createObjectURL(blob);
      var link = document.createElement('a');
      link.href = url;
      link.download = 'offline-attendance-' + new Date().toISOString().slice(0, 10) + '.json';
      link.hidden = true;
      document.body.appendChild(link);
      link.click();
      link.remove();
      window.setTimeout(function () { URL.revokeObjectURL(url); }, 1000);
    } catch (err) {
      reportError(new Error('The export could not be created. Your marks are still on this device.'));
      return Promise.reject(err);
    }
    // A browser download being triggered does not prove that the user received or
    // saved the file. Keep the IndexedDB copy; only explicit Discard deletes marks.
    return Promise.resolve().then(finishSignOut);
  }

  syncButton.addEventListener('click', function () {
    if (!navigator.onLine) {
      message.textContent = 'Connect to the internet before choosing Sync. Your marks and session are unchanged.';
      return;
    }
    message.textContent = 'Sync is not available yet. No marks were sent; stay signed in until the per-date version check is ready.';
  });
  exportButton.addEventListener('click', function () {
    error.hidden = true;
    downloadExport().catch(reportError);
  });
  discardButton.addEventListener('click', function () {
    if (!window.confirm('Discard ' + marks.length + ' unsynced mark' + (marks.length === 1 ? '' : 's') +
        ' from this device and sign out? This cannot be undone.')) return;
    clearAccountMarks().then(finishSignOut).catch(reportError);
  });

  function updateSyncState() {
    syncButton.disabled = !navigator.onLine;
    syncButton.setAttribute('aria-describedby', 'syncAvailability');
    document.getElementById('syncAvailability').textContent = navigator.onLine
      ? 'Sync is not enabled until conflict checks are implemented.'
      : 'Connect to the internet to sync.';
  }
  window.addEventListener('online', updateSyncState);
  window.addEventListener('offline', updateSyncState);
  updateSyncState();

  readAccountMarks().then(function (found) {
    marks = found;
    loading.hidden = true;
    if (!marks.length) {
      finishSignOut();
      return;
    }
    countEl.textContent = marks.length + ' unsynced ' + (marks.length === 1 ? 'mark is' : 'marks are') +
      ' stored on this device.';
    choices.hidden = false;
  }).catch(reportError);
})();
