const fs = require('fs');
const vm = require('vm');
const scriptPath = process.argv[2];
const queueEnabled = process.argv[3] === 'on';
const listeners = {};
const nodes = {};
function node(id, attrs) {
  return nodes[id] = {
    id, textContent: '', children: [], attrs: attrs || {},
    getAttribute(name) { return this.attrs[name] || ''; },
    replaceChildren() { this.children = []; },
    appendChild(child) { this.children.push(child); },
  };
}
node('offlineStatusLine', { 'data-queue-enabled': queueEnabled ? 'true' : 'false' });
if (queueEnabled) node('offlineSyncBtn');
node('offlineConnectionStatus');
node('offlineWaitingStatus');
node('offlineSyncDates');
node('offlineSendHelp');
const document = {
  getElementById(id) { return nodes[id] || null; },
  createElement(tag) { return node('generated-' + Math.random(), { tag }); },
};
const saved = new Map([
  ['attendance_draft_Math_A_2026-11-30', JSON.stringify({
    timestamp: Date.now(), students: [{ row: 11, name: 'Name withheld', code: 'p' },
      { row: 12, name: 'Name withheld', code: 'x' }],
  })],
]);
const localStorage = {
  get length() { return saved.size; },
  key(index) { return Array.from(saved.keys())[index] || null; },
  getItem(key) { return saved.get(key) || null; },
};
const marks = [
  { subject: 'Math', section: 'A', date: '2026-11-30', enrollment_id: 11, code: 'p', syncState: 'conflict' },
  { subject: 'Math', section: 'A', date: '2026-11-30', enrollment_id: 13, code: 'l' },
  { subject: 'Science', section: 'B', date: '2026-11-29', enrollment_id: 22, code: 'x', syncState: 'needs_sign_in' },
];
const indexedDB = {
  open() {
    const request = {};
    setTimeout(() => {
      request.result = {
        objectStoreNames: { contains(name) { return name === 'marks'; } },
        transaction() {
          const tx = { objectStore() { return { getAll() {
            const get = {};
            setTimeout(() => { get.result = marks; if (get.onsuccess) get.onsuccess(); }, 0);
            return get;
          } }; } };
          return tx;
        }, close() {},
      };
      if (request.onsuccess) request.onsuccess();
    }, 0);
    return request;
  },
};
const window = {
  indexedDB,
  addEventListener(type, callback) { (listeners[type] ||= []).push(callback); },
  setInterval() { return 1; },
};
const sandbox = { window, document, indexedDB, localStorage, navigator: { onLine: false },
  Map, Array, Date, Number, String, JSON, Promise, setTimeout };
vm.runInNewContext(fs.readFileSync(scriptPath, 'utf8'), sandbox);
setTimeout(() => {
  (listeners['attendance-offline-date-sent'] || []).forEach(callback =>
    callback({ detail: { date: '2026-11-28' } }));
  setTimeout(() => {
  const list = nodes.offlineSyncDates.children.map(item => ({
    title: item.children[0].textContent,
    message: item.children[1].textContent,
  }));
  process.stdout.write(JSON.stringify({
    connection: nodes.offlineConnectionStatus.textContent,
    waiting: nodes.offlineWaitingStatus.textContent,
    help: nodes.offlineSendHelp.textContent,
    list,
  }));
  }, 20);
}, 35);
