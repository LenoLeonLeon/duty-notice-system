/**
 * 离线缓存（Service Worker 侧）：负责「把界面本身存下来」，让断网时还能打开页面。
 *
 * 数据不在这里缓存 —— 通知/人员等业务数据由前端另存到 IndexedDB（见 utils/offlineCache.js）。
 *
 * 策略：
 * - 一律 **网络优先**，失败才回缓存。
 *   之前是「静态资源缓存优先」，结果部署了新版本后浏览器一直用旧 chunk，
 *   现场看到的现象就是「新功能没上线」，必须改掉。
 * - 缓存名带版本号，新 SW 激活时清掉旧缓存，避免旧资源长期占位。
 */
const CACHE_VERSION = 'v2'
const SHELL_CACHE = `duty-shell-${CACHE_VERSION}`
/** 应用外壳：断网时至少要能拿到入口页面 */
const SHELL_URLS = ['/', '/index.html']

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches
      .open(SHELL_CACHE)
      .then((c) => c.addAll(SHELL_URLS).catch(() => {}))
      .then(() => self.skipWaiting())
  )
})

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches
      .keys()
      .then((keys) => Promise.all(keys.filter((k) => k !== SHELL_CACHE).map((k) => caches.delete(k))))
      .then(() => self.clients.claim())
  )
})

/** 主线程要求预缓存一批资源（点「离线可用」时下发：入口页 + 全部 js/css） */
self.addEventListener('message', (event) => {
  const data = event.data || {}
  if (data.type !== 'PRECACHE') return
  const urls = Array.isArray(data.urls) ? data.urls : []
  event.waitUntil(
    (async () => {
      // 先清空旧缓存再灌新版本：避免上一版残留的 old chunk 继续被命中
      await caches.delete(SHELL_CACHE)
      const cache = await caches.open(SHELL_CACHE)
      for (const url of urls) {
        try {
          const req = new Request(url, { cache: 'reload' })
          const res = await fetch(req)
          if (res && res.ok) await cache.put(url, res.clone())
        } catch (e) {
          /* 单个资源失败不阻断整体：下次联网再补 */
        }
      }
      if (event.source) event.source.postMessage({ type: 'PRECACHE_DONE', count: urls.length })
    })()
  )
})

self.addEventListener('fetch', (event) => {
  const req = event.request
  if (req.method !== 'GET') return
  const url = new URL(req.url)
  if (url.origin !== self.location.origin) return
  // 接口一律走网络：断网时由前端读 IndexedDB 快照，不需要 SW 插手
  if (url.pathname.startsWith('/api/')) return
  // Service Worker 自身不要被缓存，否则更新不了
  if (url.pathname === '/sw.js') return

  // 页面导航：网络优先（必须拿最新 index.html，否则会引用旧 chunk），失败回缓存
  if (req.mode === 'navigate') {
    event.respondWith(
      fetch(req, { cache: 'no-store' })
        .then((res) => {
          const copy = res.clone()
          caches.open(SHELL_CACHE).then((c) => c.put('/', copy)).catch(() => {})
          return res
        })
        .catch(() => caches.match(req).then((hit) => hit || caches.match('/')))
    )
    return
  }

  // 静态资源：同样网络优先（保证部署新版本立刻生效），联网失败才用缓存（离线可用）
  event.respondWith(
    fetch(req)
      .then((res) => {
        if (res && res.ok) {
          const copy = res.clone()
          caches.open(SHELL_CACHE).then((c) => c.put(req, copy)).catch(() => {})
        }
        return res
      })
      .catch(() => caches.match(req))
  )
})
