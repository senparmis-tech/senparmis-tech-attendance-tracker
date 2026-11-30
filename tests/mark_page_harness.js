// Run the Mark page script with a small DOM so draft and roll-call state can be checked.
const fs = require('fs');
const vm = require('vm');

const options = JSON.parse(process.argv[3]);
const store = new Map();
const STORAGE_KEY = 'attendance_draft_' + options.subject + '_' + options.section + '_' + options.date;
if (options.draft) store.set(STORAGE_KEY, JSON.stringify(options.draft));
let nextTimer = 1;

class ClassList {
  constructor() { this.values = new Set(); }
  add(value) { this.values.add(value); }
  remove(value) { this.values.delete(value); }
  toggle(value, force) {
    const add = force === undefined ? !this.values.has(value) : !!force;
    if (add) this.values.add(value); else this.values.delete(value);
    return add;
  }
}

class Element {
  constructor(id = '') {
    this.id = id;
    this.children = [];
    this.dataset = {};
    this.style = { display: id === 'rollCallArea' || id === 'rollCardDone' ? 'none' : '' };
    this.classList = new ClassList();
    this.listeners = {};
    this.hidden = false;
    this.disabled = false;
    this.value = '';
    this.textContent = '';
    this.className = '';
    this.scrollY = 0;
  }
  append(...items) { this.children.push(...items); }
  appendChild(item) { this.children.push(item); return item; }
  replaceChildren(...items) { this.children = items; }
  addEventListener(type, handler) {
    (this.listeners[type] ||= []).push(handler);
  }
  removeEventListener(type, handler) {
    this.listeners[type] = (this.listeners[type] || []).filter(fn => fn !== handler);
  }
  setAttribute() {}
  focus() {}
  click() {
    const event = { stopPropagation() {}, preventDefault() {}, target: this };
    (this.listeners.click || []).forEach(handler => handler(event));
    if (typeof this.onclick === 'function') this.onclick(event);
  }
  getContext() {
    return { clearRect() {}, save() {}, translate() {}, rotate() {}, fillRect() {}, restore() {} };
  }
  remove() {}
}

const ids = new Map();
const element = id => {
  if (!ids.has(id)) ids.set(id, new Element(id));
  return ids.get(id);
};
const document = {
  body: new Element('body'),
  activeElement: { tagName: 'BODY' },
  getElementById: element,
  createElement: tag => new Element(tag),
  querySelector: () => new Element('date-badge-slot'),
  querySelectorAll(selector) {
    if (selector === '.fpill') {
      return ['all', 'unmarked', 'p', 'x', 'l', 'e', 'r'].map(filter => {
        const pill = new Element('button');
        pill.dataset.filter = filter;
        return pill;
      });
    }
    return [];
  },
};
const window = {
  addEventListener() {},
  dispatchEvent() {},
  matchMedia: () => ({ matches: true }),
  eclaroCsrfHeaders: headers => headers,
  scrollY: 0,
};
const context = {
  document, window,
  navigator: { onLine: true, vibrate() {} },
  localStorage: {
    getItem: key => store.has(key) ? store.get(key) : null,
    setItem: (key, value) => store.set(key, String(value)),
    removeItem: key => store.delete(key),
  },
  Event: class Event { constructor(type) { this.type = type; } },
  requestAnimationFrame: fn => fn(),
  setTimeout: () => nextTimer++,
  clearTimeout() {},
  confirm: () => true,
  fetch: async () => ({ status: 200, json: async () => ({ ok: true, version: 1 }) }),
  location: { reload() {} },
  console,
  Date, Math, Map, Set, Array, Object, Number, String, JSON, Promise,
};
vm.createContext(context);
const bootstrap = [
  'const students = ' + JSON.stringify(options.students) + ';',
  'const subject = ' + JSON.stringify(options.subject) + ';',
  'const section = ' + JSON.stringify(options.section) + ';',
  'const dateIso = ' + JSON.stringify(options.date) + ';',
  'let wasRecorded = ' + JSON.stringify(!!options.recorded) + ';',
  'const initialVersion = 0;',
  'const baseUrl = "/mark";',
  'const saveUrl = "/api/save";',
].join('\n');
vm.runInContext(bootstrap, context);
vm.runInContext(fs.readFileSync(process.argv[2], 'utf8'), context);

const list = element('studentsList');
const visibleStatuses = () => list.children.map(card => card.children[0].children[1].textContent);
if (options.action === 'roll') element('btnModeRoll').click();
if (options.action === 'undo' || options.action === 'undoThenChange') {
  element('allP').click();
  options.afterAllPresent = context.window.__attendance.students.map(student => student.code);
  options.undoWasVisible = !element('undoAllPresent').hidden;
  if (options.action === 'undo') {
    element('undoAllPresent').click();
  } else {
    list.children[0].children[1].children[1].click();
  }
}
const writeResult = () => process.stdout.write(JSON.stringify({
  codes: context.window.__attendance.students.map(student => student.code || ''),
  statuses: visibleStatuses(),
  rollLabel: element('rcCurrentPill').textContent,
  afterAllPresent: options.afterAllPresent || null,
  undoWasVisible: options.undoWasVisible || false,
  undoHidden: element('undoAllPresent').hidden,
}));
if (options.action === 'undoAfterSave') {
  element('allP').click();
  context.window.__attendance.saveAttendance(true).then(writeResult);
} else {
  writeResult();
}
