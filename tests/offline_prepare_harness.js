// Minimal browser/IndexedDB harness for the actual offline_prepare.js script.
const fs = require('fs');
const vm = require('vm');

const records = new Map();
const handlers = {};
const confirmations = [];
const root = {
  values: {
    'data-account-id': 'test-account',
    'data-subject': 'Subject A',
    'data-section': 'Section 1',
    'data-endpoint': '/api/offline_roster',
  },
  getAttribute(key) { return this.values[key] || ''; },
};
const button = { disabled: false, addEventListener(type, fn) { handlers.button = fn; } };
const removeButton = { style: {}, addEventListener(type, fn) { handlers.remove = fn; } };
const status = { textContent: '' };
const localStorage = new Map([['attendance_draft_Subject_A_Section_1_2026-11-30', '{}']]);

function makeRequest(result) {
  return { result, error: null, onsuccess: null, onerror: null };
}

const database = {
  objectStoreNames: { contains(name) { return name === 'prepared'; } },
  createObjectStore() {},
  transaction() {
    const tx = { error: null, oncomplete: null, onerror: null };
    tx.objectStore = function () {
      return {
        get(key) {
          const req = makeRequest(undefined);
          setTimeout(() => {
            req.result = records.get(key);
            if (req.onsuccess) req.onsuccess();
            if (tx.oncomplete) tx.oncomplete();
          }, 0);
          return req;
        },
        put(record) {
          const req = makeRequest(record.id);
          setTimeout(() => {
            records.set(record.id, structuredClone(record));
            if (req.onsuccess) req.onsuccess();
            if (tx.oncomplete) tx.oncomplete();
          }, 0);
          return req;
        },
        delete(key) {
          const req = makeRequest(undefined);
          setTimeout(() => {
            records.delete(key);
            if (req.onsuccess) req.onsuccess();
            if (tx.oncomplete) tx.oncomplete();
          }, 0);
          return req;
        },
      };
    };
    return tx;
  },
  close() {},
};

const indexedDB = {
  open() {
    const req = makeRequest(database);
    setTimeout(() => {
      req.result = database;
      if (req.onupgradeneeded) req.onupgradeneeded({ target: { result: database } });
      if (req.onsuccess) req.onsuccess();
    }, 0);
    return req;
  },
};

const window = {
  addEventListener(type, fn) { (handlers[type] ||= []).push(fn); },
  setInterval() { return 1; },
  confirm(message) { confirmations.push(message); return true; },
};
const sandbox = {
  window,
  document: { getElementById(id) {
    return ({ offlinePrepare: root, offlinePrepareBtn: button,
      offlinePrepareStatus: status, offlinePrepareRemove: removeButton })[id] || null;
  } },
  indexedDB,
  navigator: { onLine: true },
  localStorage: {
    get length() { return localStorage.size; },
    key(index) { return Array.from(localStorage.keys())[index] || null; },
  },
  fetch: async (url) => {
    const query = new URL(url, 'https://example.test').searchParams;
    const dates = query.getAll('date');
    return {
      ok: true,
      status: 200,
      json: async () => ({ ok: true, subject: query.get('subject'), section: query.get('section'),
        students: [{ name: 'Student One', enrollment_id: 17 }],
        versions: Object.fromEntries(dates.map((day, index) => [day, index === 0 ? 4 : 0])) }),
    };
  },
  Date,
  Promise,
  encodeURIComponent,
  setTimeout,
  console,
};
vm.createContext(sandbox);
const prepareSource = fs.readFileSync(process.argv[2], 'utf8');
vm.runInContext(prepareSource, sandbox);

const pause = (ms = 15) => new Promise(resolve => setTimeout(resolve, ms));
async function waitFor(predicate) {
  for (let i = 0; i < 100; i++) {
    if (predicate()) return;
    await pause(5);
  }
  throw new Error('Timed out waiting for IndexedDB action');
}
(async () => {
  await pause();
  await handlers.button();
  await waitFor(() => records.has('prepared'));
  const first = structuredClone(records.get('prepared'));
  const keys = Object.keys(first).sort();

  root.values['data-subject'] = 'Subject B';
  root.values['data-section'] = 'Section 2';
  button.disabled = false;
  vm.runInContext(prepareSource, sandbox);
  await pause();
  await handlers.button();
  await waitFor(() => records.get('prepared') && records.get('prepared').subject === 'Subject B');
  const replacement = structuredClone(records.get('prepared'));
  const countAfterReplace = records.size;
  const warning = confirmations[0] || '';

  await handlers.remove();
  await waitFor(() => !records.has('prepared'));
  const removed = !records.has('prepared');

  process.stdout.write(JSON.stringify({ keys, first, replacement, countAfterReplace,
    warning, removed, finalStatus: status.textContent }));
})().catch(error => {
  process.stderr.write(String(error && error.stack || error));
  process.exitCode = 1;
});
