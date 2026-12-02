// Shared, read-only status for Mark-page drafts and offline marks.
(function () {
  'use strict';

  var line = document.getElementById('offlineStatusLine');
  var connection = document.getElementById('offlineConnectionStatus');
  var waiting = document.getElementById('offlineWaitingStatus');
  if (!line || !connection || !waiting) return;

  var list = document.getElementById('offlineSyncDates');
  var toolsPanel = document.getElementById('offlineToolsPanel');
  var summaryText = document.getElementById('offlineToolsSummaryText');
  var attention = document.getElementById('offlineToolsAttention');
  var help = document.getElementById('offlineSendHelp');
  var queueEnabled = line.getAttribute('data-queue-enabled') === 'true';
  var sendAvailable = !!document.getElementById('offlineSyncBtn');
  var recentlySent = [];
  var DB_NAME = 'AttendanceOffline';
  var DB_VERSION = 2;

  function readDrafts() {
    var rows = [];
    try {
      for (var i = 0; i < localStorage.length; i++) {
        var key = localStorage.key(i);
        var match = key && /^attendance_draft_(.*)_(\d{4}-\d{2}-\d{2})$/.exec(key);
        if (!match) continue;
        var saved = JSON.parse(localStorage.getItem(key) || 'null');
        if (!saved || !Array.isArray(saved.students) ||
            !Number.isFinite(Number(saved.timestamp)) || Date.now() - Number(saved.timestamp) > 7 * 86400000) continue;
        saved.students.forEach(function (student) {
          if (student && student.code && (student.row != null || student.name)) rows.push({
            scope: match[1], date: match[2], student: String(student.row == null ? student.name : student.row), syncState: '',
          });
        });
      }
    } catch (err) {}
    return rows;
  }

  function readMarks() {
    return new Promise(function (resolve) {
      if (!window.indexedDB) { resolve([]); return; }
      var request;
      try { request = indexedDB.open(DB_NAME, DB_VERSION); }
      catch (err) { resolve([]); return; }
      request.onerror = function () { resolve([]); };
      request.onsuccess = function () {
        var db = request.result;
        if (!db.objectStoreNames.contains('marks')) { db.close(); resolve([]); return; }
        var tx = db.transaction('marks', 'readonly');
        var get = tx.objectStore('marks').getAll();
        get.onsuccess = function () {
          resolve((get.result || []).filter(function (mark) { return mark && mark.code; }).map(function (mark) {
            return {
              scope: String(mark.subject || '') + '_' + String(mark.section || ''),
              date: String(mark.date || ''),
              student: String(mark.enrollment_id),
              syncState: mark.syncState || '',
              skippedNames: mark.skippedNames || [],
            };
          }));
        };
        tx.onerror = function () { resolve([]); };
        tx.oncomplete = function () { db.close(); };
      };
    });
  }

  function sentenceCount(count) {
    return count + ' mark' + (count === 1 ? '' : 's');
  }

  function dateMessage(dateRows) {
    var states = dateRows.map(function (row) { return row.syncState; });
    if (states.indexOf('needs_sign_in') !== -1) return 'Your sign-in ended before these marks were sent. They are still on this device. ' + (sendAvailable ? 'Sign in again, then choose Send saved marks.' : 'Reconnect and sign in to review them on the Mark page.');
    if (states.indexOf('network_error') !== -1) return 'No connection reached school records. These marks are still on this device. ' + (sendAvailable ? 'Connect, then choose Send saved marks.' : 'Reconnect and open Mark when sending is available.');
    if (states.indexOf('conflict') !== -1) return 'School records for this date changed after these marks were made. An earlier save from this device may already have arrived. Keep these marks on this device and ask an administrator to compare this date before deciding what to save.';
    if (states.indexOf('rejected') !== -1) return 'School records did not accept these marks. They are still on this device. ' + (sendAvailable ? 'Open this date in Mark and check the message before trying again.' : 'Keep them on this device and check this date in Mark when sending is available.');
    if (states.indexOf('needs_review') !== -1) {
      var hasSkipped = dateRows.some(function (row) { return (row.skippedNames || []).length > 0; });
      if (hasSkipped) return 'Some student names are no longer in this section. These marks are still on this device. Check the current roster in Mark before sending again.';
      return 'We could not check whether school records changed for this date. These marks are still on this device. Ask an administrator to review this date.';
    }
    if (!queueEnabled) return 'These marks are on this device and cannot be sent yet.';
    return 'Waiting to be sent to school records.';
  }

  function refresh() {
    connection.textContent = navigator.onLine ? 'Online' : 'No signal';
    readMarks().then(function (marks) {
      var all = readDrafts().concat(marks);
      var unique = new Map();
      all.forEach(function (row) {
        var key = [row.scope, row.date, row.student].join('|');
        var existing = unique.get(key);
        if (!existing || (!existing.syncState && row.syncState)) unique.set(key, row);
      });
      var dates = new Map();
      unique.forEach(function (row) {
        var key = row.scope + '|' + row.date;
        if (!dates.has(key)) dates.set(key, { date: row.date, rows: [] });
        dates.get(key).rows.push(row);
      });
      var count = unique.size;
      if (summaryText) {
        var prepStatus = document.getElementById('offlinePrepareStatus');
        var prepared = prepStatus && prepStatus.textContent.indexOf('This section is ready for no signal') === 0;
        summaryText.textContent = count > 0 ? count + (count === 1 ? ' mark' : ' marks') + ' on this device, not sent' :
          (prepared ? 'Ready for no signal' : 'Not set up for no signal');
      }
      if (attention) {
        attention.hidden = count === 0;
        attention.setAttribute('aria-label', count ? 'Attention: marks have not been sent' : '');
      }
      if (!count) waiting.textContent = 'No marks are waiting on this device.';
      else if (!queueEnabled) waiting.textContent = sentenceCount(count) + ' are on this device and cannot be sent yet.';
      else waiting.textContent = sentenceCount(count) + ' waiting to be sent.';

      if (list) {
        list.replaceChildren();
        recentlySent.forEach(function (sent) {
          var sentItem = document.createElement('li');
          var sentHeading = document.createElement('strong');
          sentHeading.textContent = sent.date + ' · Sent';
          var sentDetail = document.createElement('span');
          sentDetail.textContent = 'These marks were sent to school records.';
          sentItem.appendChild(sentHeading);
          sentItem.appendChild(sentDetail);
          list.appendChild(sentItem);
        });
        Array.from(dates.values()).sort(function (a, b) { return a.date.localeCompare(b.date); }).forEach(function (group) {
          var item = document.createElement('li');
          var heading = document.createElement('strong');
          heading.textContent = group.date + ' · ' + sentenceCount(group.rows.length);
          var detail = document.createElement('span');
          detail.textContent = dateMessage(group.rows);
          item.appendChild(heading);
          item.appendChild(detail);
          list.appendChild(item);
        });
      }
      if (help) help.textContent = queueEnabled
        ? 'To send saved marks, reconnect, sign in, and open Mark.'
        : 'Saved marks are on this device and cannot be sent yet.';
    });
  }

  window.addEventListener('online', refresh);
  window.addEventListener('offline', refresh);
  window.addEventListener('storage', refresh);
  window.addEventListener('attendance-offline-marks-changed', refresh);
  var skipped = document.getElementById('deviceMarksSkipped');
  if (skipped && window.MutationObserver) {
    new MutationObserver(function () {
      if (skipped.children.length && toolsPanel) toolsPanel.open = true;
    }).observe(skipped, { childList: true, subtree: true });
  }
  var preparedStatus = document.getElementById('offlinePrepareStatus');
  if (preparedStatus && window.MutationObserver) {
    new MutationObserver(refresh).observe(preparedStatus, { childList: true, characterData: true, subtree: true });
  }
  window.addEventListener('attendance-offline-date-sent', function (event) {
    var detail = event.detail || {};
    recentlySent = recentlySent.filter(function (item) { return item.date !== detail.date; });
    if (detail.date) recentlySent.unshift({ date: detail.date });
    refresh();
  });
  window.setInterval(refresh, 3000);
  refresh();
})();
