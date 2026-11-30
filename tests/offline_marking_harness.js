// Exercises the public offline shell against a small in-memory IndexedDB implementation.
const fs = require('fs');
const vm = require('vm');

const mode = process.argv[3] || 'persist';
const stores = new Map([
  ['prepared', new Map()],
  ['marks', new Map()],
]);
const events = {};
const today = (() => {
  const d = new Date();
  return [d.getFullYear(), String(d.getMonth() + 1).padStart(2, '0'), String(d.getDate()).padStart(2, '0')].join('-');
})();
const student = { name: 'Student One', enrollment_id: 11 };
const prepared = {
  id: 'prepared', accountId: 'account-1', subject: 'Science', section: 'Grade 6',
  students: [student, { name: 'Student Two', enrollment_id: 12 }],
  versions: { [today]: 4 }, clientId: 'device-client-1',
  preparedAt: Date.now() - (mode === 'expired' ? 8 : 1) * 86400000,
  expiresAt: Date.now() + (mode === 'expired' ? -1 : 6) * 86400000,
};
stores.get('prepared').set('prepared', prepared);
const studentKey = JSON.stringify(['account-1', 'Science', 'Grade 6', today, 11]);
if (mode === 'expired') {
  stores.get('marks').set(studentKey, {
    key: studentKey, accountId: 'account-1', subject: 'Science', section: 'Grade 6',
    date: today, enrollment_id: 11, name: 'Student One', code: 'x', updatedAt: Date.now() - 5000,
  });
}

class Element {
  constructor(tag) {
    this.tagName = tag;
    this.children = [];
    this.attributes = {};
    this.listeners = {};
    this.textContent = '';
    this.value = '';
    this.hidden = false;
    this.disabled = false;
  }
  appendChild(child) { this.children.push(child); return child; }
  replaceChildren() { this.children = []; }
  setAttribute(key, value) { this.attributes[key] = value; }
  addEventListener(type, fn) { this.listeners[type] = fn; }
}

const nodeIds = [
  'offlineApp', 'offlineLoading', 'offlineEmpty', 'preparedSection', 'offlineError',
  'preparedSubject', 'preparedSectionName', 'classDate', 'preparedDate', 'expiredNotice',
  'legacyDraftNotice', 'studentList', 'marksStatus',
];
const nodes = Object.fromEntries(nodeIds.map(id => [id, new Element(id === 'studentList' ? 'ul' : 'div')]));
nodes.preparedSection.hidden = true;
nodes.offlineError.hidden = true;
nodes.offlineEmpty.hidden = true;
nodes.expiredNotice.hidden = true;
const document = {
  body: new Element('body'),
  getElementById(id) { return nodes[id] || null; },
  createElement(tag) { return new Element(tag); },
};

function requestResult(result) {
  return { result, error: null, onsuccess: null, onerror: null };
}
const db = {
  objectStoreNames: { contains(name) { return stores.has(name); } },
  createObjectStore(name, options) {
    if (!stores.has(name)) stores.set(name, new Map());
    return { name, keyPath: options.keyPath };
  },
  transaction(name) {
    const tx = { oncomplete: null, onerror: null, onabort: null, error: null };
    const table = stores.get(name);
    tx.objectStore = () => ({
      get(key) {
        const req = requestResult(undefined);
        setTimeout(() => {
          req.result = table.get(key);
          if (req.onsuccess) req.onsuccess();
          if (tx.oncomplete) tx.oncomplete();
        }, 0);
        return req;
      },
      getAll() {
        const req = requestResult(undefined);
        setTimeout(() => {
          req.result = Array.from(table.values());
          if (req.onsuccess) req.onsuccess();
          if (tx.oncomplete) tx.oncomplete();
        }, 0);
        return req;
      },
      put(value) {
        const req = requestResult(value.key || value.id);
        setTimeout(() => {
          table.set(value.key || value.id, structuredClone(value));
          if (req.onsuccess) req.onsuccess();
          if (tx.oncomplete) tx.oncomplete();
        }, 0);
        return req;
      },
      delete(key) {
        const req = requestResult(undefined);
        setTimeout(() => {
          table.delete(key);
          if (req.onsuccess) req.onsuccess();
          if (tx.oncomplete) tx.oncomplete();
        }, 0);
        return req;
      },
    });
    return tx;
  },
  close() {},
};
const indexedDB = {
  open() {
    const req = requestResult(db);
    setTimeout(() => {
      if (req.onupgradeneeded) req.onupgradeneeded({ target: { result: db } });
      if (req.onsuccess) req.onsuccess();
    }, 0);
    return req;
  },
};
const window = { addEventListener(type, fn) { events[type] = fn; } };
let networkRequests = 0;
let draftExists = mode === 'legacy';
const sandbox = {
  window, document, indexedDB, navigator: { onLine: false },
  localStorage: { getItem(key) {
    return draftExists && key === 'attendance_draft_Science_Grade 6_' + today ? '{}' : null;
  } },
  fetch() { networkRequests++; return Promise.reject(new Error('Network must not be used')); },
  Date, Number, JSON, Array, Promise, Error, String, setTimeout, console,
};
vm.createContext(sandbox);
const source = fs.readFileSync(process.argv[2], 'utf8');

const pause = (ms = 5) => new Promise(resolve => setTimeout(resolve, ms));
async function waitReady() {
  for (let i = 0; i < 100; i++) {
    if (!nodes.preparedSection.hidden || !nodes.offlineError.hidden) return;
    await pause();
  }
  throw new Error('Offline shell did not finish loading');
}

(async () => {
  vm.runInContext(source, sandbox);
  await waitReady();
  const firstSelect = nodes.studentList.children[0].children[1];
  let expiredWasLocked = false;
  let retainedExisting = false;
  let persistedAfterReload = false;
  let legacyDraftWasLocked = false;

  if (mode === 'expired') {
    expiredWasLocked = nodes.expiredNotice.hidden === false && firstSelect.disabled;
    retainedExisting = firstSelect.value === 'x' && stores.get('marks').has(studentKey);
  } else if (mode === 'legacy') {
    legacyDraftWasLocked = nodes.legacyDraftNotice.hidden === false && firstSelect.disabled;
  } else {
    firstSelect.value = 'p';
    firstSelect.listeners.change();
    for (let i = 0; i < 100 && !stores.get('marks').has(studentKey); i++) await pause();
    if (!stores.get('marks').has(studentKey)) throw new Error('Mark did not persist to IndexedDB');
    vm.runInContext(source, sandbox); // represents closing and reopening the offline page
    await waitReady();
    persistedAfterReload = nodes.studentList.children[0].children[1].value === 'p';
    draftExists = true;
    events.storage({ key: 'attendance_draft_Science_Grade 6_' + today, newValue: '{}' });
    for (let i = 0; i < 100 && (nodes.legacyDraftNotice.hidden ||
        !nodes.studentList.children[0].children[1].disabled); i++) await pause();
    legacyDraftWasLocked = nodes.legacyDraftNotice.hidden === false &&
      nodes.studentList.children[0].children[1].disabled;
  }

  process.stdout.write(JSON.stringify({ mode, networkRequests, date: today, expiredWasLocked,
    retainedExisting, persistedAfterReload, legacyDraftWasLocked,
    marks: Array.from(stores.get('marks').values()) }));
})().catch(err => {
  process.stderr.write(String(err && err.stack || err));
  process.exitCode = 1;
});
