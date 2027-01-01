const CACHE_VERSION = 'ydt-pwa-shell-v1'
const PRECACHE_URLS = [
  '/manifest.webmanifest',
  '/favicon.svg',
  '/icons/app-icon.svg',
  '/icons/app-icon-maskable.svg',
]

function isBypassPath(pathname) {
  return (
    pathname.startsWith('/api/')
    || pathname === '/api'
    || pathname.startsWith('/ws/')
    || pathname === '/ws'
    || pathname === '/sw.js'
  )
}

function isStaticAssetPath(pathname) {
  return (
    pathname.startsWith('/assets/')
    || pathname.startsWith('/signs/')
    || pathname.startsWith('/icons/')
    || pathname.startsWith('/images/')
    || pathname === '/manifest.webmanifest'
    || pathname === '/favicon.svg'
    || pathname === '/favicon.ico'
  )
}

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches.open(CACHE_VERSION)
      .then((cache) => Promise.allSettled(PRECACHE_URLS.map((url) => cache.add(url))))
      .finally(() => self.skipWaiting()),
  )
})

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(
        keys
          .filter((key) => key !== CACHE_VERSION)
          .map((key) => caches.delete(key)),
      ))
      .then(() => self.clients.claim()),
  )
})

self.addEventListener('fetch', (event) => {
  const { request } = event
  if (request.method !== 'GET') return

  let url
  try {
    url = new URL(request.url)
  } catch {
    return
  }

  if (url.origin !== self.location.origin) return
  if (isBypassPath(url.pathname)) return

  // Network-first for HTML navigation requests so hashed asset references never go stale
  if (request.mode === 'navigate' || url.pathname === '/' || url.pathname === '/index.html') {
    event.respondWith(
      fetch(request)
        .then((response) => {
          if (response && response.ok && response.type === 'basic') {
            const copy = response.clone()
            caches.open(CACHE_VERSION)
              .then((cache) => cache.put('/index.html', copy))
              .catch(() => {})
          }
          return response
        })
        .catch(() => caches.match('/index.html').then((cached) => cached || caches.match(request))),
    )
    return
  }

  // Cache-first for static immutable/vector resources
  if (isStaticAssetPath(url.pathname)) {
    event.respondWith(
      caches.match(request).then((cached) => {
        if (cached) return cached
        return fetch(request).then((response) => {
          if (response && response.ok && response.type === 'basic') {
            const copy = response.clone()
            caches.open(CACHE_VERSION)
              .then((cache) => cache.put(request, copy))
              .catch(() => {})
          }
          return response
        })
      }),
    )
  }
})
