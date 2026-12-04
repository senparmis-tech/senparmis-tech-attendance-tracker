// ============================================================================
// MARK ATTENDANCE — MOBILE-FIRST ENHANCED (Gestures + Haptics + Offline)
// ============================================================================

// --- Constants & Config ---
const CODES = ['p', 'x', 'l', 'e', 'r'];
const CODE_NAMES = { p: 'Present', x: 'Absent', l: 'Late', e: 'Excused', r: 'Recited' };
const CODE_LETTERS = { p: 'P', x: 'A', l: 'L', e: 'E', r: 'R' };
const CODE_COLORS = {
  p: { bg: 'var(--pbg)', border: 'var(--p-border)', text: 'var(--p-ink)', solid: 'var(--p)' },
  x: { bg: 'var(--xbg)', border: 'var(--x-border)', text: 'var(--x-ink)', solid: 'var(--x)' },
  l: { bg: 'var(--lbg)', border: 'var(--l-border)', text: 'var(--l-ink)', solid: 'var(--l)' },
  e: { bg: 'var(--ebg)', border: 'var(--e-border)', text: 'var(--e-ink)', solid: 'var(--e)' },
  r: { bg: 'var(--rbg)', border: 'var(--r-border)', text: 'var(--r-ink)', solid: 'var(--r)' },
};

// --- State ---
let dirty = false;
let curRollIndex = 0;
let activeFilter = 'all';
let searchQuery = '';
let isOnline = navigator.onLine;
let pendingSync = false;
let lastSavedState = null;
let attendanceVersion = initialVersion;
let legacyDraft = false;
let legacySaveConfirmed = false;
let conflictPayload = null;
let allPresentUndoCodes = null;
let offlineImportedRecords = [];
let offlineImportedVersionUnknown = false;
let rollCallStartTime = Date.now();
let studentStartTime = Date.now();
let gestureStartX = 0;
let gestureStartY = 0;
let isGesturing = false;
let currentGestureStudent = null;

// --- DOM Elements ---
const els = {
  list: document.getElementById('studentsList'),
  search: document.getElementById('search'),
  clearSearch: document.getElementById('clearSearch'),
  emptyMsg: document.getElementById('emptyFilterMsg'),
  toast: document.getElementById('toast'),
  saveBtn: document.getElementById('save'),
  saveDot: document.getElementById('saveDot'),
  saveText: document.getElementById('saveBtnText'),
  topic: document.getElementById('topic'),
  btnList: document.getElementById('btnModeList'),
  btnRoll: document.getElementById('btnModeRoll'),
  listView: document.getElementById('listViewArea'),
  rollView: document.getElementById('rollCallArea'),
  rcIndex: document.getElementById('rcStudentIndex'),
  rcName: document.getElementById('rcStudentName'),
  rcPill: document.getElementById('rcCurrentPill'),
  rcProgress: document.getElementById('rollProgressBar'),
  rcCounter: document.getElementById('rollCounterText'),
  rcPercent: document.getElementById('rollPercentText'),
  rcMain: document.getElementById('rollCardMain'),
  rcDone: document.getElementById('rollCardDone'),
  rcStats: document.getElementById('doneStatsSummary'),
  mobileDock: document.getElementById('mobileDock'),
  dockCounts: document.getElementById('dockCounts'),
  undoAllPresent: document.getElementById('undoAllPresent'),
};

// --- Utility: Haptics ---
function haptic(type = 'light') {
  try {
    if (!navigator.vibrate) return;
    const patterns = {
      light: 10,
      medium: 18,
      heavy: 30,
      success: [15, 50, 15],
      error: [30, 40, 30],
      warning: [10, 30, 10, 30, 10],
      select: 5,
    };
    navigator.vibrate(patterns[type] || patterns.light);
  } catch (e) {}
}

// --- Utility: Toast ---
function toast(msg, type = 'ok') {
  const t = els.toast;
  t.textContent = msg;
  t.className = 'toast ' + (type === 'err' ? 'err' : type === 'warn' ? 'warn' : 'ok');
  t.style.display = 'block';
  t.style.animation = 'toastIn 0.25s cubic-bezier(0.34, 1.56, 0.64, 1)';
  clearTimeout(t._timer);
  t._timer = setTimeout(() => {
    t.style.animation = 'toastOut 0.2s ease-in';
    setTimeout(() => { t.style.display = 'none'; }, 200);
  }, type === 'err' ? 5000 : 2400);
}

// --- Utility: Confetti Celebration ---
function celebrate() {
  if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) return;
  const canvas = document.createElement('canvas');
  canvas.style.cssText = 'position:fixed;top:0;left:0;width:100%;height:100%;pointer-events:none;z-index:9999;';
  document.body.appendChild(canvas);
  const ctx = canvas.getContext('2d');
  const W = canvas.width = window.innerWidth;
  const H = canvas.height = window.innerHeight;
  const pieces = Array.from({ length: 60 }, () => ({
    x: Math.random() * W,
    y: -20,
    size: 8 + Math.random() * 10,
    color: ['var(--p)', 'var(--blue-500)', 'var(--r)', 'var(--l)', '#fff'][Math.floor(Math.random() * 5)],
    vx: (Math.random() - 0.5) * 6,
    vy: 2 + Math.random() * 4,
    rot: Math.random() * 360,
    vr: (Math.random() - 0.5) * 10,
  }));
  function tick() {
    ctx.clearRect(0, 0, W, H);
    let alive = 0;
    pieces.forEach(p => {
      p.y += p.vy; p.x += p.vx; p.rot += p.vr; p.vy += 0.08;
      ctx.save();
      ctx.translate(p.x, p.y);
      ctx.rotate(p.rot * Math.PI / 180);
      ctx.fillStyle = p.color;
      ctx.fillRect(-p.size/2, -p.size/2, p.size, p.size);
      ctx.restore();
      if (p.y < H + 50) alive++;
    });
    if (alive) requestAnimationFrame(tick);
    else { canvas.remove(); }
  }
  tick();
}

// --- Utility: Optimistic Storage ---
const STORAGE_KEY = 'attendance_draft_' + subject + '_' + section + '_' + dateIso;
function saveDraft() {
  const state = {
    students: students.map(s => ({ row: s.row, name: s.name, code: s.code })),
    topic: els.topic?.value || '',
    timestamp: Date.now(),
  };
  if (Number.isInteger(attendanceVersion) && (!legacyDraft || legacySaveConfirmed)) {
    state.base_version = attendanceVersion;
  }
  if (offlineImportedRecords.length) {
    state.offline_import_records = offlineImportedRecords;
    state.offline_version_unknown = offlineImportedVersionUnknown;
  }
  localStorage.setItem(STORAGE_KEY, JSON.stringify(state));
  lastSavedState = state;
  window.dispatchEvent(new Event('attendance-offline-marks-changed'));
}

function loadDraft() {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) return false;
    const state = JSON.parse(raw);
    if (Date.now() - state.timestamp > 7 * 24 * 60 * 60 * 1000) { clearDraft(); return false; }
    const map = new Map(state.students.map(s => [s.row, s.code]));
    let restored = 0;
    students.forEach(s => { if (map.has(s.row)) { s.code = map.get(s.row); restored++; } });
    if (els.topic && Object.prototype.hasOwnProperty.call(state, 'topic')) els.topic.value = state.topic || '';
    if (restored > 0) {
      if (Number.isInteger(state.base_version) && state.base_version >= 0) {
        attendanceVersion = state.base_version;
      } else {
        legacyDraft = true;
      }
      if (Array.isArray(state.offline_import_records)) {
        offlineImportedRecords = state.offline_import_records;
        offlineImportedVersionUnknown = !!state.offline_version_unknown;
      }
      toast(`Restored ${restored} saved mark${restored > 1 ? 's' : ''} from this device.`, 'ok');
      return true;
    }
    return false;
  } catch (e) { return false; }
}

function openOfflineMarksDb() {
  return new Promise((resolve, reject) => {
    if (!window.indexedDB) { reject(new Error('Device marks are not available in this browser.')); return; }
    const request = window.indexedDB.open('AttendanceOffline', 2);
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error || new Error('Could not open device marks.'));
  });
}

function readOfflineMarks() {
  return openOfflineMarksDb().then(db => new Promise((resolve, reject) => {
    if (!db.objectStoreNames.contains('marks')) { db.close(); resolve([]); return; }
    const tx = db.transaction('marks', 'readonly');
    const request = tx.objectStore('marks').getAll();
    request.onsuccess = () => resolve(request.result || []);
    request.onerror = () => reject(request.error || new Error('Could not read device marks.'));
    tx.oncomplete = () => db.close();
    tx.onerror = () => { db.close(); reject(tx.error); };
  }));
}

function deleteOfflineMarkKeys(keys) {
  if (!keys.length) return Promise.resolve();
  return openOfflineMarksDb().then(db => new Promise((resolve, reject) => {
    const tx = db.transaction('marks', 'readwrite');
    const store = tx.objectStore('marks');
    keys.forEach(key => store.delete(key));
    tx.oncomplete = () => { db.close(); resolve(); };
    tx.onerror = () => { db.close(); reject(tx.error || new Error('Could not remove saved device marks.')); };
    tx.onabort = () => { db.close(); reject(tx.error || new Error('Could not remove saved device marks.')); };
  }));
}

function normalizeMarkName(name) { return String(name || '').trim().replace(/\s+/g, ' ').toLocaleLowerCase(); }

async function loadMarksFromDevice() {
  const status = document.getElementById('deviceMarksStatus');
  const skippedList = document.getElementById('deviceMarksSkipped');
  const setStatus = value => { if (status) status.textContent = value; };
  try {
    const all = await readOfflineMarks();
    const records = all.filter(mark => String(mark.accountId) === String(document.getElementById('loadDeviceMarks').dataset.accountId) &&
      mark.subject === subject && mark.section === section && mark.date === dateIso);
    if (!records.length) { setStatus('No marks for this date are saved on this device.'); return false; }
    if (students.some(student => !!student.code) && !confirm('This date already has marks. Load marks from this device and replace them?')) return false;

    const roster = new Map();
    students.forEach(student => {
      const key = normalizeMarkName(student.name);
      if (!roster.has(key)) roster.set(key, []);
      roster.get(key).push(student);
    });
    students.forEach(student => { student.code = ''; });
    const imported = [];
    const namesToList = [];
    let loaded = 0;
    records.forEach(mark => {
      const matches = roster.get(normalizeMarkName(mark.name)) || [];
      const matched = matches.length === 1;
      if (matched) { matches[0].code = mark.code || ''; loaded++; }
      else namesToList.push(mark.name + (matches.length ? ' (name matches more than one student)' : ' (no longer in this section)'));
      imported.push({ key: mark.key, name: mark.name, matched });
    });
    const versions = records.map(mark => mark.base_version).filter(version => Number.isInteger(version) && version >= 0);
    offlineImportedVersionUnknown = versions.length !== records.length;
    attendanceVersion = offlineImportedVersionUnknown ? 0 : Math.min(...versions);
    legacyDraft = offlineImportedVersionUnknown;
    legacySaveConfirmed = false;
    offlineImportedRecords = imported;
    dirty = true;
    saveDraft();
    paint();
    setStatus(`Loaded ${loaded} marks from this device. Not saved to school records yet. Review, then press Save.`);
    if (skippedList) {
      skippedList.replaceChildren();
      if (namesToList.length) {
        const item = document.createElement('li');
        item.textContent = 'These names were not loaded and will stay on this device: ' + namesToList.join(', ');
        skippedList.appendChild(item);
      }
    }
    return true;
  } catch (err) {
    setStatus(err.message || 'Could not load marks from this device.');
    return false;
  }
}

async function removeConfirmedDeviceMarks(data) {
  if (!offlineImportedRecords.length) return;
  const skipped = new Set((Array.isArray(data.skipped) ? data.skipped : []).map(normalizeMarkName));
  const removable = offlineImportedRecords.filter(record => record.matched && !skipped.has(normalizeMarkName(record.name)));
  const retained = offlineImportedRecords.filter(record => !record.matched || skipped.has(normalizeMarkName(record.name)));
  try {
    await deleteOfflineMarkKeys(removable.map(record => record.key));
    window.dispatchEvent(new Event('attendance-offline-marks-changed'));
    offlineImportedRecords = [];
    offlineImportedVersionUnknown = false;
    const list = document.getElementById('deviceMarksSkipped');
    if (list) {
      list.replaceChildren();
      if (retained.length) {
        const item = document.createElement('li');
        item.textContent = 'These marks were not saved and stay on this device: ' + retained.map(record => record.name).join(', ');
        list.appendChild(item);
      }
    }
  } catch (err) {
    toast('Attendance was saved, but some marks remain on this device.', 'warn');
  }
}

function clearDraft() {
  localStorage.removeItem(STORAGE_KEY);
  lastSavedState = null;
  window.dispatchEvent(new Event('attendance-offline-marks-changed'));
}

// --- Utility: Online/Offline ---
function updateOnlineStatus() {
  isOnline = navigator.onLine;
  document.body.classList.toggle('offline', !isOnline);
  if (els.saveBtn) els.saveBtn.title = isOnline ? 'Save to school records (Ctrl+S)' : 'Save on this device';
  if (els.saveText && !els.saveBtn.disabled) els.saveText.textContent = isOnline ? 'Save to school records' : 'Save on this device';
  if (!isOnline) toast('No signal. Changes will be saved on this device.', 'warn');
  else if (pendingSync) { toast('Online again. Sending saved attendance to school records.', 'ok'); syncPending(); }
}
window.addEventListener('online', updateOnlineStatus);
window.addEventListener('offline', updateOnlineStatus);
updateOnlineStatus();

// --- Sync Logic ---
async function syncPending() {
  if (!isOnline || !dirty) return;
  pendingSync = true;
  try {
    await saveAttendance(true);
    pendingSync = false;
  } catch (e) {
    pendingSync = false;
  }
}

// --- Core Render ---
const studentEls = [];

students.forEach((s, idx) => {
  if (!s.code) s.code = '';
  const card = createStudentCard(s, idx);
  els.list.appendChild(card.el);
  studentEls.push(card);
});

function createStudentCard(student, index) {
  const card = document.createElement('div');
  card.className = 'student-card';
  card.dataset.name = student.name.toLowerCase();
  card.dataset.index = index;
  card.dataset.row = student.row;
  card.style.transform = 'translateY(10px)';
  card.style.opacity = '0';
  card.style.transition = 'opacity 0.3s ease, transform 0.3s cubic-bezier(0.34, 1.56, 0.64, 1)';
  requestAnimationFrame(() => { card.style.transform = 'translateY(0)'; card.style.opacity = '1'; });

  const header = document.createElement('div');
  header.className = 'student-card-head';

  const idName = document.createElement('div');
  idName.className = 'student-id-name';

  const num = document.createElement('span');
  num.className = 'student-num-badge';
  num.textContent = '#' + (index + 1);

  const name = document.createElement('span');
  name.className = 'student-name-text';
  name.textContent = student.name;

  idName.append(num, name);

  const badge = document.createElement('span');
  badge.className = 'student-status-chip blank';
  badge.textContent = 'Unmarked';

  header.append(idName, badge);

  const grid = document.createElement('div');
  grid.className = 'thumb-buttons-grid';
  const btnMap = {};

  CODES.forEach(c => {
    const btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'cb ' + c;
    btn.dataset.code = c;
    btn.dataset.index = index;
    btn.innerHTML = `<strong>${CODE_LETTERS[c]}</strong><small>${CODE_NAMES[c]}</small>`;
    btn.addEventListener('click', e => {
      e.stopPropagation();
      haptic('light');
      selectCode(index, c);
    });
    // Touch ripple
    btn.addEventListener('touchstart', () => btn.style.transform = 'scale(0.96)', { passive: true });
    btn.addEventListener('touchend', () => btn.style.transform = '', { passive: true });
    btn.addEventListener('touchcancel', () => btn.style.transform = '', { passive: true });
    grid.appendChild(btn);
    btnMap[c] = btn;
  });

  card.append(header, grid);

  // Swipe gesture on card for quick actions
  let touchStartX = 0, touchStartY = 0;
  card.addEventListener('touchstart', e => {
    touchStartX = e.touches[0].clientX;
    touchStartY = e.touches[0].clientY;
    card.style.transition = 'none';
  }, { passive: true });
  card.addEventListener('touchmove', e => {
    const dx = e.touches[0].clientX - touchStartX;
    const dy = e.touches[0].clientY - touchStartY;
    if (Math.abs(dx) > Math.abs(dy) && Math.abs(dx) > 20) {
      e.preventDefault();
      card.style.transform = `translateX(${Math.max(-80, Math.min(80, dx))}px)`;
      // Show hint
      if (dx > 40) card.dataset.swipeHint = 'present';
      else if (dx < -40) card.dataset.swipeHint = 'absent';
      else delete card.dataset.swipeHint;
    }
  }, { passive: false });
  card.addEventListener('touchend', e => {
    card.style.transition = 'transform 0.2s cubic-bezier(0.34, 1.56, 0.64, 1)';
    const dx = e.changedTouches[0].clientX - touchStartX;
    if (dx > 60) selectCode(index, 'p');
    else if (dx < -60) selectCode(index, 'x');
    card.style.transform = '';
    delete card.dataset.swipeHint;
  }, { passive: true });

  return { el: card, badge, buttons: btnMap, student };
}

// --- Paint / Update UI ---
function paint() {
  const counts = { p: 0, x: 0, l: 0, e: 0, r: 0, unmarked: 0 };
  let visibleCount = 0;

  studentEls.forEach(item => {
    const code = item.student.code;
    if (code && counts.hasOwnProperty(code)) counts[code]++;
    else counts.unmarked++;

    CODES.forEach(c => item.buttons[c].classList.toggle('on', c === code));

    item.badge.className = 'student-status-chip ' + (code || 'blank');
    item.badge.textContent = code ? CODE_NAMES[code] : 'Unmarked';
    if (code) item.badge.classList.add(code);

    const matchesSearch = !searchQuery || item.student.name.toLowerCase().includes(searchQuery);
    let matchesFilter = true;
    if (activeFilter === 'unmarked') matchesFilter = !code;
    else if (activeFilter !== 'all') matchesFilter = (code === activeFilter);

    const visible = matchesSearch && matchesFilter;
    item.el.style.display = visible ? '' : 'none';
    if (visible) visibleCount++;
  });

  els.emptyMsg.style.display = visibleCount === 0 && (searchQuery || activeFilter !== 'all') ? 'block' : 'none';

  const total = students.length;
  const markedTotal = total - counts.unmarked;
  const progLabel = document.getElementById('markedProgressLabel');
  const progSub = document.getElementById('markedProgressSub');
  const progFill = document.getElementById('markedProgressFill');
  if (progLabel) progLabel.textContent = `${markedTotal} / ${total} marked`;
  if (progSub) progSub.textContent = counts.unmarked === 0 ? 'All students marked' : `${counts.unmarked} unmarked`;
  if (progFill) progFill.style.width = (total > 0 ? Math.round((markedTotal / total) * 100) : 0) + '%';

  ['all', 'unmarked', 'p', 'x', 'l', 'e', 'r'].forEach((f, i) => {
    const el = document.getElementById('fcount-' + f);
    if (el) el.textContent = f === 'all' ? total : (f === 'unmarked' ? counts.unmarked : counts[f]);
  });

  ['cp', 'cx', 'cl', 'ce', 'cr'].forEach((id, i) => {
    const el = document.getElementById(id);
    const code = CODES[i];
    if (el) el.textContent = `${CODE_LETTERS[code]} ${counts[code]}`;
  });

  if (els.saveDot) els.saveDot.classList.toggle('dirty', dirty);
  if (els.saveText) els.saveText.textContent = dirty ? (isOnline ? 'Save to school records *' : 'Save on this device *') : (isOnline ? 'Save to school records' : 'Save on this device');
  if (els.saveBtn) els.saveBtn.classList.toggle('dirty', dirty);

  if (els.rollView.style.display !== 'none') renderRollCall();

  // Auto-save draft every 2s when dirty
  if (dirty) { clearTimeout(paint._draftTimer); paint._draftTimer = setTimeout(saveDraft, 2000); }
}

// --- Filter Pills ---
document.querySelectorAll('.fpill').forEach(pill => {
  pill.addEventListener('click', () => {
    haptic('select');
    document.querySelectorAll('.fpill').forEach(p => p.classList.remove('on'));
    pill.classList.add('on');
    activeFilter = pill.dataset.filter;
    paint();
  });
});

// --- Search ---
els.search.addEventListener('input', e => {
  searchQuery = e.target.value.toLowerCase().trim();
  els.clearSearch.style.display = searchQuery ? 'flex' : 'none';
  paint();
});
els.clearSearch.addEventListener('click', () => {
  haptic('light');
  els.search.value = '';
  searchQuery = '';
  els.clearSearch.style.display = 'none';
  els.search.focus();
  paint();
});

// --- View Mode Toggle ---
function setMode(mode) {
  haptic('medium');
  if (mode === 'roll') {
    els.listView.style.display = 'none';
    els.rollView.style.display = 'block';
    els.btnRoll.classList.add('on');
    els.btnList.classList.remove('on');
    curRollIndex = 0;
    rollCallStartTime = Date.now();
    studentStartTime = Date.now();
    renderRollCall();
  } else {
    els.listView.style.display = 'block';
    els.rollView.style.display = 'none';
    els.btnList.classList.add('on');
    els.btnRoll.classList.remove('on');
  }
}
els.btnList.addEventListener('click', () => setMode('list'));
els.btnRoll.addEventListener('click', () => setMode('roll'));

// --- List View Actions ---
function selectCode(index, code) {
  if (els.saveBtn.disabled) return;
  if (students[index].code === code) return;
  clearAllPresentUndo();
  students[index].code = code;
  dirty = true;
  paint();
  haptic('medium');
}

function clearAllPresentUndo() {
  allPresentUndoCodes = null;
  if (els.undoAllPresent) els.undoAllPresent.hidden = true;
}

function markAllPresent() {
  if (els.saveBtn.disabled) return;
  haptic('success');
  allPresentUndoCodes = students.map(s => s.code || '');
  students.forEach(s => s.code = 'p');
  if (els.undoAllPresent) els.undoAllPresent.hidden = false;
  dirty = true;
  paint();
  toast('Everyone is marked Present. You can undo this until you change a mark or save.', 'ok');
}

document.getElementById('allP').addEventListener('click', markAllPresent);
if (els.undoAllPresent) els.undoAllPresent.addEventListener('click', () => {
  if (!allPresentUndoCodes || els.saveBtn.disabled) return;
  students.forEach((s, i) => { s.code = allPresentUndoCodes[i] || ''; });
  clearAllPresentUndo();
  dirty = true;
  paint();
  toast('Previous marks restored.', 'ok');
});

document.getElementById('clearAll').addEventListener('click', () => {
  if (els.saveBtn.disabled) return;
  if (!confirm('Clear all attendance marks for this date?')) return;
  clearAllPresentUndo();
  haptic('warning');
  students.forEach(s => s.code = '');
  dirty = true;
  paint();
  toast('Attendance cleared', 'warn');
});

// --- Roll-Call Mode ---
function renderRollCall() {
  const total = students.length;
  if (curRollIndex >= total) {
    showRollComplete();
    return;
  }
  els.rcMain.style.display = 'block';
  els.rcDone.style.display = 'none';

  const s = students[curRollIndex];
  els.rcIndex.textContent = `Student ${curRollIndex + 1} of ${total}`;
  els.rcName.textContent = s.name;

  const code = s.code;
  els.rcPill.textContent = code ? `Currently: ${CODE_NAMES[code]}` : 'Not marked yet';
  els.rcPill.className = 'rc-current-pill ' + (code || 'blank');
  if (code) els.rcPill.classList.add(code);

  const pct = Math.round((curRollIndex / total) * 100);
  els.rcProgress.style.width = pct + '%';
  els.rcCounter.textContent = `Student ${curRollIndex + 1} of ${total}`;
  els.rcPercent.textContent = pct + '%';

  studentStartTime = Date.now();
}

function showRollComplete() {
  els.rcMain.style.display = 'none';
  els.rcDone.style.display = 'block';
  els.rcProgress.style.width = '100%';
  els.rcCounter.textContent = `All ${students.length} Students Checked`;
  els.rcPercent.textContent = '100%';

  const counts = { p: 0, x: 0, l: 0, e: 0, r: 0 };
  students.forEach(s => { if (s.code) counts[s.code]++; });
  els.rcStats.innerHTML =
    '<span class="dcount s-p">P ' + counts.p + '</span>' +
    '<span class="dcount s-x">A ' + counts.x + '</span>' +
    '<span class="dcount s-l">L ' + counts.l + '</span>' +
    '<span class="dcount s-e">E ' + counts.e + '</span>' +
    '<span class="dcount s-r">R ' + counts.r + '</span>';

  celebrate();
  haptic('success');
  toast('Roll call complete!', 'ok');
}

// Roll-call big buttons
document.querySelectorAll('.rc-big-btn').forEach(btn => {
  btn.addEventListener('click', () => handleRollSelect(btn.dataset.code));
  btn.addEventListener('touchstart', () => btn.style.transform = 'scale(0.96)', { passive: true });
  btn.addEventListener('touchend', () => btn.style.transform = '', { passive: true });
  btn.addEventListener('touchcancel', () => btn.style.transform = '', { passive: true });
});

function handleRollSelect(code) {
  if (els.saveBtn.disabled) return;
  haptic('medium');
  clearAllPresentUndo();
  students[curRollIndex].code = code;
  dirty = true;
  curRollIndex++;
  paint();
  renderRollCall();
}

document.getElementById('rcBtnPrev').addEventListener('click', () => {
  haptic('light');
  if (curRollIndex > 0) { curRollIndex--; renderRollCall(); }
});
document.getElementById('rcBtnSkip').addEventListener('click', () => {
  haptic('light');
  if (curRollIndex < students.length) { curRollIndex++; renderRollCall(); }
});
document.getElementById('rcBtnSwitchList').addEventListener('click', () => setMode('list'));
document.getElementById('doneReviewBtn').addEventListener('click', () => { curRollIndex = 0; setMode('list'); });
document.getElementById('doneSaveBtn').addEventListener('click', saveAttendance);

// --- Keyboard Shortcuts ---
window.addEventListener('keydown', e => {
  if (['INPUT', 'TEXTAREA', 'SELECT'].includes(document.activeElement.tagName)) return;
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 's') {
    e.preventDefault(); saveAttendance(); return;
  }
  if (els.rollView.style.display !== 'none') {
    const k = e.key.toLowerCase();
    if (CODES.includes(k)) { handleRollSelect(k); }
    else if (k === 'arrowleft') { document.getElementById('rcBtnPrev').click(); }
    else if (k === 'arrowright') { document.getElementById('rcBtnSkip').click(); }
    else if (k === 'backspace' && curRollIndex > 0) { curRollIndex--; renderRollCall(); haptic('light'); }
  }
});

// --- Roll-Call Swipe Gestures (on flashcard) ---
const rcCard = els.rcMain;
rcCard.addEventListener('touchstart', e => {
  gestureStartX = e.touches[0].clientX;
  gestureStartY = e.touches[0].clientY;
  isGesturing = true;
  rcCard.style.transition = 'none';
}, { passive: true });
rcCard.addEventListener('touchmove', e => {
  if (!isGesturing) return;
  const dx = e.touches[0].clientX - gestureStartX;
  const dy = e.touches[0].clientY - gestureStartY;
  if (Math.abs(dx) > Math.abs(dy) && Math.abs(dx) > 15) {
    e.preventDefault();
    const clamped = Math.max(-100, Math.min(100, dx));
    rcCard.style.transform = `translateX(${clamped}px) rotate(${clamped * 0.05}deg)`;
    // Visual hint
    if (dx > 50) rcCard.dataset.gesture = 'right';
    else if (dx < -50) rcCard.dataset.gesture = 'left';
    else delete rcCard.dataset.gesture;
  }
}, { passive: false });
rcCard.addEventListener('touchend', e => {
  if (!isGesturing) return;
  isGesturing = false;
  rcCard.style.transition = 'transform 0.25s cubic-bezier(0.34, 1.56, 0.64, 1)';
  const dx = e.changedTouches[0].clientX - gestureStartX;
  const dy = e.changedTouches[0].clientY - gestureStartY;
  rcCard.style.transform = '';
  delete rcCard.dataset.gesture;

  if (Math.abs(dx) > Math.abs(dy)) {
    if (dx > 70) { handleRollSelect('p'); } // Swipe right = Present
    else if (dx < -70) { handleRollSelect('x'); } // Swipe left = Absent
    else if (dy < -70) { handleRollSelect('l'); } // Swipe up = Late
    else if (dy > 70) { handleRollSelect('e'); } // Swipe down = Excused
  }
}, { passive: true });

// --- Topic input dirty tracking ---
if (els.topic) {
  els.topic.addEventListener('input', () => {
    dirty = true;
    if (els.saveDot) els.saveDot.classList.add('dirty');
  });
}

// --- Save / Sync ---
async function saveAttendance(silent = false) {
  const unmarked = students.filter(s => !s.code).length;
  if (unmarked === students.length && !wasRecorded) {
    if (!silent) toast('No students have been marked yet. Mark attendance or choose All Present before saving.', 'err');
    return false;
  }
  if (unmarked > 0 && !silent) {
    if (!confirm(`${unmarked} students are unmarked. They won't count in attendance rates, but printed sheets show them as Present. Save anyway?`)) return false;
  }

  if (legacyDraft && !legacySaveConfirmed) {
    showLegacyDraftWarning(() => {
      legacySaveConfirmed = true;
      legacyDraft = false;
      attendanceVersion = offlineImportedVersionUnknown ? 0 : initialVersion;
      saveDraft();
      saveAttendance(silent);
    });
    return false;
  }

  els.saveBtn.disabled = true;
  if (els.undoAllPresent && allPresentUndoCodes) els.undoAllPresent.disabled = true;
  if (els.saveText) els.saveText.textContent = 'Saving...';

  const payload = {
    subject,
    section: typeof section !== 'undefined' ? section : '',
    date: dateIso,
    base_version: attendanceVersion,
    topic: els.topic?.value || '',
    marks: students.map(s => ({ row: s.row, name: s.name, code: s.code, clear: !s.code })),
  };

  try {
    const res = await fetch(saveUrl, {
      method: 'POST',
      headers: window.eclaroCsrfHeaders({ 'Content-Type': 'application/json' }),
      body: JSON.stringify(payload),
    });
    const data = await res.json();
    if (res.status === 409 && data.conflict) {
      dirty = true;
      saveDraft();
      showAttendanceConflict(payload, data);
      return false;
    }
    if (data.ok) {
      attendanceVersion = data.version;
      await removeConfirmedDeviceMarks(data);
      dirty = false;
      wasRecorded = true;
      clearAllPresentUndo();
      clearDraft();
      haptic('success');
      if (!silent) toast('Attendance saved to school records.', 'ok');
      const badgeSlot = document.querySelector('.date-badge-slot');
      if (badgeSlot) badgeSlot.innerHTML = '<span class="badge done">✓ Saved</span>';
      if (els.saveDot) els.saveDot.classList.remove('dirty');
      if (els.saveText) els.saveText.textContent = isOnline ? 'Save to school records' : 'Save on this device';
      pendingSync = false;
      legacySaveConfirmed = false;
      return true;
    } else {
      throw new Error(data.error || 'Save failed');
    }
  } catch (err) {
    dirty = true;
    saveDraft(); // Keep local draft
    if (!isOnline) {
      pendingSync = true;
      if (!silent) toast('Attendance saved on this device. It has not been sent to school records yet.', 'warn');
    } else {
      if (!silent) toast('Could not confirm the save. Your draft is kept. Try again to check school records.', 'warn');
    }
    if (els.saveText) els.saveText.textContent = isOnline ? 'Save to school records' : 'Save on this device';
    return false;
  } finally {
    els.saveBtn.disabled = false;
    if (els.undoAllPresent) els.undoAllPresent.disabled = false;
    paint();
  }
}
els.saveBtn.addEventListener('click', () => saveAttendance());
const loadDeviceMarksButton = document.getElementById('loadDeviceMarks');
if (loadDeviceMarksButton) loadDeviceMarksButton.addEventListener('click', loadMarksFromDevice);

function showLegacyDraftWarning(onContinue) {
  const dialog = document.getElementById('legacyDraftWarning');
  if (dialog.open) return;
  const keep = document.getElementById('cancelLegacySave');
  const proceed = document.getElementById('confirmLegacySave');
  const done = value => {
    dialog.close();
    keep.removeEventListener('click', cancel);
    proceed.removeEventListener('click', confirm);
    if (value) onContinue();
  };
  const cancel = () => done(false);
  const confirm = () => done(true);
  keep.addEventListener('click', cancel);
  proceed.addEventListener('click', confirm);
  dialog.showModal();
  keep.focus();
}

function statusName(code) {
  return code ? (CODE_NAMES[code] || code) : 'Unmarked';
}

function showAttendanceConflict(payload, serverState) {
  conflictPayload = payload;
  const dialog = document.getElementById('attendanceConflict');
  const list = document.getElementById('attendanceConflictDiff');
  const latest = new Map((serverState.marks || []).map(mark => [mark.name.toLowerCase(), mark.code || '']));
  const draftNames = new Set(payload.marks.map(mark => mark.name.toLowerCase()));
  list.replaceChildren();
  payload.marks.forEach(mark => {
    const hasStudent = latest.has(mark.name.toLowerCase());
    const current = latest.get(mark.name.toLowerCase()) || '';
    if (hasStudent && (mark.code || '') === current) return;
    const item = document.createElement('li');
    item.textContent = hasStudent
      ? `${mark.name}: your draft says ${statusName(mark.code)}; school records say ${statusName(current)}.`
      : `${mark.name}: this student is no longer in the current section.`;
    list.appendChild(item);
  });
  (serverState.marks || []).forEach(mark => {
    if (draftNames.has(mark.name.toLowerCase())) return;
    const item = document.createElement('li');
    item.textContent = `${mark.name}: this student was added after your draft started. School records say ${statusName(mark.code)}.`;
    list.appendChild(item);
  });
  if ((payload.topic || '') !== (serverState.topic || '')) {
    const item = document.createElement('li');
    item.textContent = `Topic: your draft says “${payload.topic || 'None'}”; school records say “${serverState.topic || 'None'}”.`;
    list.appendChild(item);
  }
  if (!list.children.length) {
    const item = document.createElement('li');
    item.textContent = 'The marks match. The save may have reached school records before the connection was lost.';
    list.appendChild(item);
  }
  document.getElementById('keepSchoolRecords').onclick = () => {
    dialog.close();
    applyServerAttendance(serverState);
    clearDraft();
    offlineImportedRecords = [];
    offlineImportedVersionUnknown = false;
    conflictPayload = null;
    dirty = false;
    paint();
    toast('Kept the school records. The saved draft was cleared.', 'ok');
  };
  document.getElementById('overwriteAttendance').onclick = () => {
    dialog.close();
    attendanceVersion = serverState.version;
    if (conflictPayload) {
      saveDraft();
      const retry = conflictPayload;
      conflictPayload = null;
      sendAttendance(retry);
    }
  };
  dialog.showModal();
  document.getElementById('keepSchoolRecords').focus();
}

function applyServerAttendance(serverState) {
  const byName = new Map((serverState.marks || []).map(mark => [mark.name.toLowerCase(), mark.code || '']));
  students.forEach(student => { student.code = byName.get(student.name.toLowerCase()) || ''; });
  if (els.topic) els.topic.value = serverState.topic || '';
  attendanceVersion = serverState.version;
  wasRecorded = true;
}

async function sendAttendance(payload) {
  els.saveBtn.disabled = true;
  if (els.undoAllPresent && allPresentUndoCodes) els.undoAllPresent.disabled = true;
  if (els.saveText) els.saveText.textContent = 'Saving...';
  try {
    const res = await fetch(saveUrl, {
      method: 'POST',
      headers: window.eclaroCsrfHeaders({ 'Content-Type': 'application/json' }),
      body: JSON.stringify({ ...payload, base_version: attendanceVersion }),
    });
    const data = await res.json();
    if (res.status === 409 && data.conflict) {
      showAttendanceConflict(payload, data);
      return false;
    }
    if (!data.ok) throw new Error(data.error || 'Save failed');
    attendanceVersion = data.version;
    await removeConfirmedDeviceMarks(data);
    dirty = false;
    wasRecorded = true;
    clearAllPresentUndo();
    clearDraft();
    if (els.saveDot) els.saveDot.classList.remove('dirty');
    if (els.saveText) els.saveText.textContent = isOnline ? 'Save to school records' : 'Save on this device';
    toast('Attendance saved to school records.', 'ok');
    return true;
  } catch (err) {
    dirty = true;
    saveDraft();
    toast('Could not confirm the save. Your draft is kept. Try again to check school records.', 'warn');
    return false;
  } finally {
    els.saveBtn.disabled = false;
    if (els.undoAllPresent) els.undoAllPresent.disabled = false;
    paint();
  }
}

// --- Before Unload ---
window.addEventListener('beforeunload', e => {
  if (dirty) {
    saveDraft();
    e.preventDefault();
    e.returnValue = 'You have unsaved attendance changes.';
  }
});

// --- Restore Draft on Load ---
if (loadDraft()) {
  dirty = true;
  paint();
}

// --- Pull to Refresh (List View) ---
let pullStartY = 0, pullCurrentY = 0, pulling = false;
const pullThreshold = 80;
const listContainer = els.listView;

listContainer.addEventListener('touchstart', e => {
  if (window.scrollY === 0) {
    pullStartY = e.touches[0].clientY;
    pulling = true;
    listContainer.style.transition = 'none';
  }
}, { passive: true });
listContainer.addEventListener('touchmove', e => {
  if (!pulling) return;
  pullCurrentY = e.touches[0].clientY;
  const dy = pullCurrentY - pullStartY;
  if (dy > 10) {
    e.preventDefault();
    const progress = Math.min(1, dy / pullThreshold);
    listContainer.style.transform = `translateY(${dy * 0.5}px)`;
    listContainer.style.opacity = 1 - progress * 0.3;
    if (dy > pullThreshold) listContainer.dataset.pullReady = 'true';
    else delete listContainer.dataset.pullReady;
  }
}, { passive: false });
listContainer.addEventListener('touchend', () => {
  if (!pulling) return;
  pulling = false;
  listContainer.style.transition = 'transform 0.3s cubic-bezier(0.34, 1.56, 0.64, 1), opacity 0.3s';
  if (listContainer.dataset.pullReady) {
    haptic('medium');
    toast('Refreshing...', 'ok');
    setTimeout(() => { location.reload(); }, 300);
  }
  listContainer.style.transform = '';
  listContainer.style.opacity = '';
  delete listContainer.dataset.pullReady;
}, { passive: true });

// The service worker is registered once, from base.html, at /sw.js.

// --- Initialize ---
paint();

// --- Export for debugging ---
window.__attendance = { students, paint, saveAttendance, toast, haptic, loadMarksFromDevice };
