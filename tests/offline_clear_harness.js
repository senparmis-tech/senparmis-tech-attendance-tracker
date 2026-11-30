// Verifies prepared-roster cleanup never mutates the unsynced marks store.
const fs = require('fs');
const vm = require('vm');

const mode = process.argv[3];
const stores = new Map([
  ['prepared', new Map([['prepared', { id: 'prepared', students: [] }]])],
  ['marks', new Map([['mark-1', { key: 'mark-1', accountId: 'account-1', code: 'p' }]])],
]);
const handlers = {};
const root = { getAttribute(key) { return ({
  'data-account-id': 'account-1', 'data-subject': 'Science',
  'data-section': 'Grade 6', 'data-endpoint': '/api/offline_roster',
})[key] || ''; } };
const button = { addEventListener(type, fn) { handlers.prepare = fn; }, disabled: false };
const remove = { style: {}, addEventListener(type, fn) { handlers.remove = fn; } };
const status = { textContent: '' };
const document = { getElementById(id) {
  return ({ offlinePrepare: root, offlinePrepareBtn: button,
    offlinePrepareStatus: status, offlinePrepareRemove: remove })[id] || null;
} };
function req(result) { return { result, error: null }; }
const db = {
  objectStoreNames: { contains(name) { return stores.has(name); } },
  createObjectStore(name) { stores.set(name, new Map()); },
  transaction(name) {
    const tx = { oncomplete: null, onerror: null, error: null };
    tx.objectStore = () => ({
      get(key) { const r = req(undefined); setTimeout(() => {
        r.result = stores.get(name).get(key);
        if (r.onsuccess) r.onsuccess();
        if (tx.oncomplete) tx.oncomplete();
      }, 0); return r; },
      put(value) { const r = req(value.id); setTimeout(() => {
        stores.get(name).set(value.id, value);
        if (tx.oncomplete) tx.oncomplete();
      }, 0); return r; },
      delete(key) { const r = req(undefined); setTimeout(() => {
        stores.get(name).delete(key);
        if (tx.oncomplete) tx.oncomplete();
      }, 0); return r; },
    });
    return tx;
  },
  close() {},
};
const indexedDB = { open() { const r = req(db); setTimeout(() => {
  if (r.onupgradeneeded) r.onupgradeneeded({ target: { result: db } });
  if (r.onsuccess) r.onsuccess();
}, 0); return r; } };
const channels = [];
class BroadcastChannel {
  constructor() { channels.push(this); }
  postMessage() {}
  close() {}
}
const window = {
  BroadcastChannel,
  addEventListener(type, fn) { (handlers[type] ||= []).push(fn); },
  setInterval(fn) { handlers.interval = fn; return 1; },
  confirm() { return true; },
};
let rosterStatus = 200;
let fetchCalls = 0;
const sandbox = {
  window, BroadcastChannel, document, indexedDB, navigator: { onLine: true },
  localStorage: { length: 0, key() { return null; }, setItem() {} },
  fetch: async (url) => {
    fetchCalls++;
    return { ok: rosterStatus === 200, status: rosterStatus,
      json: async () => ({ ok: rosterStatus === 200, subject: 'Science', section: 'Grade 6', students: [] }) };
  },
  Date, Promise, encodeURIComponent, setTimeout, console,
};
vm.createContext(sandbox);
vm.runInContext(fs.readFileSync(process.argv[2], 'utf8'), sandbox);
const pause = (ms = 15) => new Promise(resolve => setTimeout(resolve, ms));
(async () => {
  await pause();
  if (mode === 'roster401' || mode === 'roster403') {
    rosterStatus = mode === 'roster401' ? 401 : 403;
    await handlers.prepare();
  } else if (mode === 'expiry401' || mode === 'expiry403') {
    rosterStatus = mode === 'expiry401' ? 401 : 403;
    handlers.interval();
  } else if (mode === 'broadcast') {
    channels.find(channel => channel.onmessage).onmessage({ data: 'clear' });
  } else if (mode === 'storage') {
    handlers.storage[0]({ key: 'attendance-offline-logout', newValue: '1' });
  } else if (mode === 'prepared-clear') {
    await window.clearPreparedOffline();
  } else if (mode === 'remove') {
    await handlers.remove();
  }
  const shouldFetch = mode === 'roster401' || mode === 'roster403' || mode === 'expiry401' ||
    mode === 'expiry403';
  if (shouldFetch) {
    for (let i = 0; i < 100 && fetchCalls === 0; i++) await pause(5);
  }
  await pause(40);
  process.stdout.write(JSON.stringify({
    prepared: stores.get('prepared').has('prepared'),
    marks: Array.from(stores.get('marks').values()),
  }));
})().catch(error => { process.stderr.write(String(error.stack || error)); process.exitCode = 1; });
