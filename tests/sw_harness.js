// Loads static/js/sw.js with stubbed service-worker globals and reports, as JSON, what the
// worker would cache and which responses it would return. Used by
// tests/test_offline_worker.py; not shipped to the browser.
const fs = require('fs');
const vm = require('vm');

const source = fs.readFileSync(process.argv[2], 'utf8');

const out = { precached: [], deleted: [], puts: [], handled: {} };
const handlers = {};
const stored = new Map();

class FakeResponse {
  constructor(body, options) {
    this.body = body;
    this.status = (options && options.status) || 200;
    this.ok = this.status >= 200 && this.status < 300;
  }
  clone() { return this; }
}

let network = async () => new FakeResponse('ok');

function keyOf(request) {
  return typeof request === 'string' ? request : request.url;
}

const cache = {
  addAll: async (urls) => {
    out.precached.push(...urls);
    urls.forEach((url) => stored.set(url, new FakeResponse('precached')));
  },
  put: async (request, response) => {
    out.puts.push(keyOf(request));
    stored.set(keyOf(request), response);
  },
  match: async (request) => stored.get(keyOf(request)),
};

const caches = {
  open: async () => cache,
  match: async (request) => stored.get(keyOf(request)),
  keys: async () => ['attendance-v4-csrf', 'attendance-static-v5', 'attendance-static-v6'],
  delete: async (key) => { out.deleted.push(key); },
};

const sandbox = {
  self: {
    addEventListener: (type, fn) => { handlers[type] = fn; },
    skipWaiting: () => {},
    clients: { claim: async () => {}, matchAll: async () => [] },
    registration: { showNotification: async () => {} },
  },
  caches,
  fetch: async (request) => network(request),
  Response: FakeResponse,
  URL,
  location: { origin: 'https://example.test' },
  console,
  setTimeout,
  clearTimeout,
  MessageChannel: class {},
  indexedDB: undefined,
};

vm.createContext(sandbox);
vm.runInContext(source, sandbox);

function runWaitUntil(handler, event) {
  if (!handler) throw new Error('worker did not register a handler');
  let promise;
  handler(Object.assign({ waitUntil: (p) => { promise = p; } }, event));
  return promise;
}

function fireFetch(url, method = 'GET', mode = 'no-cors') {
  let handled = false;
  let responsePromise;
  handlers.fetch({
    request: { url, method, mode },
    respondWith: (p) => { handled = true; responsePromise = p; },
  });
  return { handled, responsePromise };
}

(async () => {
  await runWaitUntil(handlers.install, {});
  await runWaitUntil(handlers.activate, {});

  // 1. A successful navigation is passed through and never cached.
  network = async () => new FakeResponse('page-from-network');
  const page = fireFetch('https://example.test/mark', 'GET', 'navigate');
  const pageResponse = await page.responsePromise;
  out.handled.page = page.handled;
  out.pageBody = pageResponse.body;
  out.pageCached = out.puts.some((url) => url.includes('/mark'));

  // 2. A failed navigation gets the cached public shell.
  network = async () => { throw new Error('offline'); };
  const failed = fireFetch('https://example.test/records', 'GET', 'navigate');
  const failedResponse = await failed.responsePromise;
  out.handled.records = failed.handled;
  out.failedNavigationBody = failedResponse.body;

  // 3. API requests are never handled.
  network = async () => new FakeResponse('api-response');
  const api = fireFetch('https://example.test/api/save');
  out.handled.api = api.handled;

  // 4. A cross-origin navigation is not handled.
  const crossNavigation = fireFetch('https://cdn.example.net/mark', 'GET', 'navigate');
  out.handled.crossOrigin = crossNavigation.handled;

  // 5. A POST is not handled.
  const postStatic = fireFetch('https://example.test/static/css/app.css', 'POST');
  out.handled.postStatic = postStatic.handled;

  // 6. A public static asset is network-first and cached.
  const staticAsset = fireFetch('https://example.test/static/css/app.css');
  out.handled.staticAsset = staticAsset.handled;
  if (staticAsset.responsePromise) await staticAsset.responsePromise;

  out.firstScenarioPuts = out.puts.slice();

  // --- Static files are network-first: the cache is only the offline fallback. ---
  const url = 'https://example.test/static/css/mark.css';
  network = async () => new FakeResponse('v1');
  const first = fireFetch(url);
  const firstResponse = await first.responsePromise;

  network = async () => new FakeResponse('v2');
  const second = fireFetch(url);
  const secondResponse = await second.responsePromise;

  network = async () => { throw new Error('network down'); };
  const fallback = fireFetch(url);
  const fallbackResponse = await fallback.responsePromise;

  const uncached = fireFetch('https://example.test/static/css/print.css');
  const uncachedResponse = await uncached.responsePromise;

  out.networkFirst = {
    firstBody: firstResponse.body,
    secondBody: secondResponse.body,
    fallbackBody: fallbackResponse.body,
    fallbackStatus: fallbackResponse.status,
    uncachedStatus: uncachedResponse.status,
    puts: out.puts.slice(out.firstScenarioPuts.length),
  };

  process.stdout.write(JSON.stringify(out));
})().catch((error) => {
  console.error(error && error.stack ? error.stack : String(error));
  process.exit(1);
});
