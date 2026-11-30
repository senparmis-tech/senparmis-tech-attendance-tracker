// ============================================================================
// SENPARMIS TECH ATTENDANCE TRACKER — SERVICE WORKER
// Caches public static files only. Page HTML and API responses are never cached:
// they contain class rosters and per-user data, and a shared device must not keep them.
// Static files are fetched network-first; the cache is only the fallback when the
// network fails, so an updated file replaces the copy held on the device.
// ============================================================================

const CACHE_NAME = 'attendance-static-v8';
// Public, non-personal files only. '/offline' is the data-free shell; every entry must return
// HTTP 200 or installation fails.
const STATIC_ASSETS = [
  '/offline',
  '/static/js/offline.js',
  '/static/js/offline_status.js',
  '/static/css/offline-status.css',
  '/static/css/app.css',
  '/static/css/mark.css',
  '/static/js/mark.js',
  '/static/manifest.json',
];

// The only cacheable requests are same-origin GETs served from /static/.
function isCacheableStatic(request, url) {
  return request.method === 'GET'
    && url.origin === location.origin
    && url.pathname.startsWith('/static/');
}

self.addEventListener('install', event => {
  event.waitUntil(
    caches.open(CACHE_NAME).then(cache => cache.addAll(STATIC_ASSETS))
  );
  self.skipWaiting();
});

self.addEventListener('activate', event => {
  event.waitUntil(
    caches.keys()
      .then(keys => Promise.all(keys.filter(k => k !== CACHE_NAME).map(k => caches.delete(k))))
      .then(() => self.clients.claim())
  );
});

self.addEventListener('fetch', event => {
  let url;
  try {
    url = new URL(event.request.url);
  } catch (e) {
    return;
  }

  // Public static files: network-first, with the cache used only when the network fails.
  if (isCacheableStatic(event.request, url)) {
    event.respondWith(networkFirst(event.request));
    return;
  }

  // Page navigations: pass straight through to the network and NEVER cache the response.
  // Only when the network fails is the public shell served, so a real page (with rosters)
  // is never stored on the device.
  if (event.request.mode === 'navigate' && url.origin === location.origin) {
    event.respondWith(navigationFallback(event.request));
  }

  // Everything else (/api/, POSTs, cross-origin requests) is left completely alone.
});

async function navigationFallback(request) {
  try {
    return await fetch(request);
  } catch (e) {
    const shell = await caches.match('/offline');
    return shell || new Response('Offline', { status: 503 });
  }
}

async function networkFirst(request) {
  try {
    const response = await fetch(request);
    if (response.ok) {
      const cache = await caches.open(CACHE_NAME);
      cache.put(request, response.clone());
    }
    return response;
  } catch (e) {
    // Only when the network fails does the cached copy get used.
    const cached = await caches.match(request);
    if (cached) return cached;
    return new Response('Offline', { status: 503 });
  }
}

// Background Sync for attendance saves
self.addEventListener('sync', event => {
  if (event.tag === 'attendance-sync') {
    event.waitUntil(syncAttendance());
  }
});

async function requestCsrfToken(client) {
  if (!client) throw new Error('Open the attendance page to resume secure background sync.');
  return new Promise((resolve, reject) => {
    const channel = new MessageChannel();
    const timeout = setTimeout(() => {
      channel.port1.close();
      reject(new Error('Could not obtain the current CSRF token. Reopen the attendance page and retry.'));
    }, 5000);
    channel.port1.onmessage = event => {
      clearTimeout(timeout);
      channel.port1.close();
      const token = event.data && event.data.csrfToken;
      if (token) resolve(token);
      else reject(new Error('The active page did not provide a CSRF token.'));
    };
    client.postMessage({ type: 'csrf-token-request' }, [channel.port2]);
  });
}

async function syncAttendance() {
  const clients = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
  clients.forEach(client => client.postMessage({ type: 'sync-start' }));

  try {
    // Get pending attendance data from IndexedDB
    const pending = await getPendingAttendance();
    if (pending.length) {
      const csrfToken = await requestCsrfToken(clients[0]);
      for (const item of pending) {
        const response = await fetch(item.url, {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            'X-CSRF-Token': csrfToken,
          },
          body: JSON.stringify(item.data),
        });
        if (!response.ok) {
          throw new Error('Background attendance sync failed (' + response.status + '). Pending data was kept for retry.');
        }
        await deletePendingAttendance(item.id);
      }
    }
    clients.forEach(client => client.postMessage({ type: 'sync-complete' }));
  } catch (e) {
    clients.forEach(client => client.postMessage({ type: 'sync-failed', error: e.message }));
  }
}

// IndexedDB helpers for offline queue
function openDB() {
  return new Promise((resolve, reject) => {
    const request = indexedDB.open('AttendanceDB', 1);
    request.onerror = () => reject(request.error);
    request.onsuccess = () => resolve(request.result);
    request.onupgradeneeded = e => {
      const db = e.target.result;
      if (!db.objectStoreNames.contains('pending')) {
        db.createObjectStore('pending', { keyPath: 'id', autoIncrement: true });
      }
    };
  });
}

function getPendingAttendance() {
  return openDB().then(db => new Promise((resolve, reject) => {
    const tx = db.transaction('pending', 'readonly');
    const store = tx.objectStore('pending');
    const request = store.getAll();
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error);
  }));
}

function deletePendingAttendance(id) {
  return openDB().then(db => new Promise((resolve, reject) => {
    const tx = db.transaction('pending', 'readwrite');
    const store = tx.objectStore('pending');
    const request = store.delete(id);
    request.onsuccess = () => resolve();
    request.onerror = () => reject(request.error);
  }));
}

// Push notifications (future enhancement)
self.addEventListener('push', event => {
  if (!event.data) return;
  const data = event.data.json();
  event.waitUntil(
    self.registration.showNotification(data.title, {
      body: data.body,
      icon: '/static/img/icon-192.png',
      badge: '/static/img/badge-72.png',
      tag: data.tag,
      data: data.url,
    })
  );
});

self.addEventListener('notificationclick', event => {
  event.notification.close();
  if (event.notification.data) {
    event.waitUntil(clients.openWindow(event.notification.data));
  }
});
