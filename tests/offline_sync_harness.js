// Exercises the authenticated Mark-page sync client with an in-memory IndexedDB.
const fs = require('fs');
const vm = require('vm');

const mode = process.argv[3] || 'success';
const stores = new Map([
  ['prepared', new Map([['prepared', {
    id: 'prepared', accountId: 'account-1', subject: 'Science', section: 'Grade 6',
    versions: { '2032-03-04': 4 }, clientId: 'device-client-1',
  }]])],
  ['marks', new Map([['mark-1', {
    key: 'mark-1', accountId: 'account-1', subject: 'Science', section: 'Grade 6',
    date: '2032-03-04', enrollment_id: 11, name: 'Student One', code: 'p',
    base_version: 4, clientId: 'device-client-1', queuedAt: 123, updatedAt: 456,
  }]])],
]);
const originalMark = structuredClone(stores.get('marks').get('mark-1'));
const handlers = {};
const root = { getAttribute(key) { return ({
  'data-account-id': 'account-1', 'data-subject': 'Science',
  'data-section': 'Grade 6', 'data-save-endpoint': '/api/save',
})[key] || ''; } };
const button = { disabled: false, addEventListener(type, fn) { handlers.click = fn; } };
const status = { textContent: '' };
const document = { getElementById(id) {
  return ({ offlineSync: root, offlineSyncBtn: button, offlineSyncStatus: status })[id] || null;
} };
function request(result) { return { result, error: null, onsuccess: null, onerror: null }; }
const db = {
  objectStoreNames: { contains(name) { return stores.has(name); } },
  transaction(names) {
    const tableNames = Array.isArray(names) ? names : [names];
    const tx = { oncomplete: null, onerror: null, onabort: null, error: null };
    tx.objectStore = name => {
      if (!tableNames.includes(name)) throw new Error('Store not in transaction');
      const table = stores.get(name);
      return {
        getAll() { const r = request(undefined); setTimeout(() => {
          r.result = Array.from(table.values());
          if (r.onsuccess) r.onsuccess();
          if (tx.oncomplete) tx.oncomplete();
        }, 0); return r; },
        put(value) { setTimeout(() => {
          table.set(value.key || value.id, structuredClone(value));
          if (tx.oncomplete) tx.oncomplete();
        }, 0); return request(value.key || value.id); },
        delete(key) { setTimeout(() => {
          table.delete(key);
          if (tx.oncomplete) tx.oncomplete();
        }, 0); return request(undefined); },
      };
    };
    return tx;
  },
  close() {},
};
const indexedDB = { open() { const r = request(db); setTimeout(() => {
  if (r.onsuccess) r.onsuccess();
}, 0); return r; } };
const window = {
  addEventListener(type, fn) { (handlers[type] ||= []).push(fn); },
  eclaroCsrfHeaders(headers) { return Object.assign({}, headers, { 'X-CSRF-Token': 'live-test-token' }); },
};
let requestOptions;
const sandbox = {
  window, document, indexedDB, navigator: { onLine: true },
  fetch: async (_url, options) => {
    requestOptions = options;
    if (mode === 'network') throw new Error('offline');
    if (mode === 'auth401' || mode === 'auth403') return {
      ok: false, status: mode === 'auth401' ? 401 : 403,
      json: async () => ({ ok: false, error: 'Sign in again.' }),
    };
    if (mode === 'conflict') return { ok: false, status: 409, json: async () => ({ ok: false, version: 5 }) };
    if (mode === 'skipped') return { ok: true, status: 200,
      json: async () => ({ ok: true, version: 5, skipped: ['Removed Student'] }) };
    return { ok: true, status: 200, json: async () => ({ ok: true, version: 5, skipped: [] }) };
  },
  Date, Number, Math, JSON, Array, Promise, Error, String, setTimeout, console,
};
vm.createContext(sandbox);
vm.runInContext(fs.readFileSync(process.argv[2], 'utf8'), sandbox);
const pause = (ms = 10) => new Promise(resolve => setTimeout(resolve, ms));
(async () => {
  await pause();
  await handlers.click();
  await new Promise((resolve, reject) => {
    let remaining = 100;
    const check = () => {
      const finished = mode === 'success'
        ? !stores.get('marks').size && stores.get('prepared').get('prepared').versions['2032-03-04'] === 5
        : mode === 'skipped'
          ? stores.get('marks').get('mark-1')?.syncState === 'needs_review'
          : mode === 'conflict'
            ? stores.get('marks').get('mark-1')?.syncState === 'conflict'
            : mode === 'network'
              ? stores.get('marks').get('mark-1')?.syncState === 'network_error'
              : mode === 'auth401' || mode === 'auth403'
                ? stores.get('marks').get('mark-1')?.syncState === 'needs_sign_in'
              : false;
      if (finished) { resolve(); return; }
      if (!remaining--) { reject(new Error('Timed out waiting for sync result')); return; }
      setTimeout(check, 10);
    };
    check();
  });
  await pause(30);
  process.stdout.write(JSON.stringify({
    status: status.textContent,
    buttonDisabled: button.disabled,
    marks: Array.from(stores.get('marks').values()),
    prepared: stores.get('prepared').get('prepared'),
    originalMark,
    requestOptions,
    csrfStored: JSON.stringify(originalMark).toLowerCase().includes('csrf') ||
      JSON.stringify(originalMark).includes('live-test-token'),
  }));
})().catch(err => { process.stderr.write(String(err.stack || err)); process.exitCode = 1; });
