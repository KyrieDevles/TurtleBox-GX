// TurtleBox offline support. The page files are refreshed on every visit (network first); the big layout and
// template files are kept until a new version of them is published (site.json says which).
var PAGE = 'tbx-page';
var DATA = 'tbx-data';

self.addEventListener('install', function (e) { self.skipWaiting(); });
self.addEventListener('activate', function (e) { e.waitUntil(self.clients.claim()); });

function isData(url) { return /\/(layout|templates)\//.test(url); }

self.addEventListener('fetch', function (e) {
  var req = e.request;
  if (req.method !== 'GET') return;
  var url = new URL(req.url);
  if (url.origin !== location.origin) return;
  if (isData(url.pathname)) {
    // Layout files carry their version in the address (?v=...): a cached copy is always right.
    e.respondWith(caches.open(DATA).then(function (c) {
      return c.match(req).then(function (hit) {
        if (hit) return hit;
        return fetch(req).then(function (r) {
          if (r.ok) {
            c.put(req, r.clone());
            // Older versions of the same file are dropped.
            c.keys().then(function (ks) { ks.forEach(function (k) { var u = new URL(k.url); if (u.pathname === url.pathname && u.search !== url.search) c.delete(k); }); });
          }
          return r;
        });
      });
    }));
    return;
  }
  e.respondWith(fetch(req).then(function (r) {
    if (r.ok) { var copy = r.clone(); caches.open(PAGE).then(function (c) { c.put(req, copy); }); }
    return r;
  }).catch(function () {
    return caches.open(PAGE).then(function (c) { return c.match(req).then(function (hit) { return hit || c.match('./'); }); });
  }));
});
