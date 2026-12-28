/**
 * Prowosma Service Worker
 * Dev: immediately unregisters itself to avoid intercepting Vite HMR
 * Prod: caches API + static assets for offline support
 */

const IS_DEV = self.location.hostname === 'localhost' ||
               self.location.hostname === '127.0.0.1';

// In development: no caching (Vite serves everything), but stay installed so desktop notifications work locally too.
if (IS_DEV) {
  self.addEventListener('install',  () => self.skipWaiting());
  self.addEventListener('activate', (e) => e.waitUntil(self.clients.claim()));
} else {
  // ── Production only ─────────────────────────────────────────
  // v2: the v1 cache could hold an HTML page saved under the name of a script of an older build; a new name drops all of it.
  const STATIC = 'prowosma-static-v3';
  const API    = 'prowosma-api-v2';
  const NAV_TIMEOUT_MS = 12000;   // a server that accepts the connection and then says nothing must not leave a blank tab

  // Shown only when the network is down AND no copy of the app is saved. It retries by itself, so the person never has to know what to do.
  const OFFLINE_PAGE = '<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Prowosma</title>' +
    '<style>body{font-family:system-ui,sans-serif;background:#0b1030;color:#fff;display:flex;min-height:100vh;align-items:center;justify-content:center;margin:0;text-align:center}main{max-width:420px;padding:24px}button{margin-top:16px;border:0;border-radius:8px;padding:10px 18px;font-weight:700;cursor:pointer}</style></head><body><main>' +
    '<h1>Can\u2019t reach Prowosma right now</h1><p>Your connection may be down, or the server is restarting. This page tries again by itself every few seconds.</p>' +
    '<button onclick="location.reload()">Try now</button></main><script>setInterval(function(){fetch("/version.json?t="+Date.now(),{cache:"no-store"}).then(function(r){if(r.ok)location.reload()}).catch(function(){})},5000)</script></body></html>';

  self.addEventListener('install', (e) => {
    e.waitUntil(
      caches.open(STATIC)
        .then(c => c.addAll(['/manifest.json']))
        .catch(() => {})
        // The app page itself is saved at install too, so the very first dropped connection after an update still has something to show.
        .then(() => caches.open(STATIC).then(c => c.add(new Request('/index.html', { cache: 'reload' }))).catch(() => {}))
        .then(() => self.skipWaiting())
    );
  });

  self.addEventListener('activate', (e) => {
    e.waitUntil(
      caches.keys()
        .then(keys => Promise.all(
          keys.filter(k => k !== STATIC && k !== API).map(k => caches.delete(k))
        ))
        .then(() => self.clients.claim())
    );
  });

  self.addEventListener('fetch', (e) => {
    const { request } = e;
    const url = new URL(request.url);
    if (request.method !== 'GET') return;
    if (url.pathname.startsWith('/ws')) return;

    // API — network first, cached fallback
    if (url.pathname.startsWith('/api/')) {
      e.respondWith(
        fetch(request.clone()).then(res => {
          // Clone SYNCHRONOUSLY, immediately, before any async gap. The
          // previous version called res.clone() inside caches.open()'s
          // .then() callback — but caches.open() is itself async and
          // wasn't awaited, so `return res` below already handed the
          // original response to the page (which starts reading its body
          // right away) well before that later .then() ever ran. By the
          // time it did, the body stream was already locked/consumed,
          // and .clone() failed with "Response body is already used".
          // Cloning here, in the same tick the response arrives, avoids
          // that race entirely — the clone is made before anyone (the
          // page, or this same caching code) has touched the body.
          if (res.ok && !url.pathname.startsWith('/api/auth/')) {
            const resClone = res.clone();
            caches.open(API).then(c => c.put(request, resClone)).catch(() => {});   // a full disk must not break the page
          }
          return res;
        }).catch(async () => {
          const cached = await caches.match(request);
          return cached || new Response(
            JSON.stringify({ error: 'Offline' }),
            { status: 503, headers: { 'Content-Type': 'application/json' } }
          );
        })
      );
      return;
    }

    // Navigation — network first (with a time limit), the last saved copy of the app if the network fails, and only then the retrying offline page.
    if (request.mode === 'navigate') {
      e.respondWith((async () => {
        try {
          let timer;
          const res = await Promise.race([
            fetch(request),
            new Promise((_, no) => { timer = setTimeout(() => no(new Error('timeout')), NAV_TIMEOUT_MS); }),
          ]).finally(() => clearTimeout(timer));
          if (res.ok && (res.headers.get('content-type') || '').includes('text/html')) {
            const copy = res.clone();
            caches.open(STATIC).then(c => c.put('/index.html', copy)).catch(() => {});
          }
          // A server that is mid-restart answers 502/503/504: a saved copy of the app is better than showing that error page.
          if (res.status >= 502 && res.status <= 504) {
            const cached = await caches.match('/index.html');
            return cached || new Response(OFFLINE_PAGE, { status: 503, headers: { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' } });
          }
          return res;
        } catch {
          const cached = await caches.match('/index.html');
          return cached || new Response(OFFLINE_PAGE, { status: 503, headers: { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' } });
        }
      })());
      return;
    }

    // Built files (/assets/…) carry a hash of their content in the name, so they never change: cache first. But only keep a real file —
    // when a file of an older build is gone, the server may answer with the app's HTML page instead, and keeping THAT under the file's name
    // would break the page until someone cleared the browser's data.
    if (url.pathname.startsWith('/assets/')) {
      e.respondWith(
        caches.match(request).then(cached => cached ||
          fetch(request).then(res => {
            const type = res.headers.get('content-type') || '';
            if (res.ok && !type.includes('text/html')) {
              const resClone = res.clone();
              caches.open(STATIC).then(c => c.put(request, resClone));
            }
            return res;
          }).catch(() => Response.error())
        )
      );
      return;
    }

    // Everything else (icons, manifest, …) — network first, cached copy only when offline
    e.respondWith(
      fetch(request).then(res => {
        if (res.ok && !(res.headers.get('content-type') || '').includes('text/html')) {
          const resClone = res.clone();
          caches.open(STATIC).then(c => c.put(request, resClone));
        }
        return res;
      }).catch(async () => (await caches.match(request)) || Response.error())
    );
  });

}

// Desktop notifications (Web Push) - in development and production alike.
self.addEventListener('push', (e) => {
  let data = { title: 'Prowosma', body: 'You have a new notification' };
  try { data = e.data?.json() || data; } catch { /* malformed push payload, use default */ }
  e.waitUntil(self.registration.showNotification(data.title, {
    body: data.body, icon: '/icons/icon-192.png', badge: '/icons/icon-72.png',
    data: { url: data.url || '/' },
    tag: data.tag, renotify: !!data.tag,
    actions: [{ action: 'open', title: 'Open' }, { action: 'dismiss', title: 'Dismiss' }],
  }));
});

self.addEventListener('notificationclick', (e) => {
  e.notification.close();
  if (e.action === 'dismiss') return;
  const url = e.notification.data?.url || '/';
  e.waitUntil(
    clients.matchAll({ type: 'window', includeUncontrolled: true }).then(async (wins) => {
      // Prowosma already open: bring it forward on the right page. Otherwise open it.
      const win = wins.find(c => c.url.includes(url)) || wins[0];
      if (!win) return clients.openWindow(url);
      await win.focus();
      if (!win.url.includes(url) && 'navigate' in win) { try { await win.navigate(url); } catch { return clients.openWindow(url); } }
    })
  );
});
