import { defineStore } from 'pinia'
import { noticeApi, personApi, personStatusApi } from '../api/index.js'
import { saveSnapshot, loadSnapshot, clearSnapshot, requestKey, pathKeyOf } from '../utils/offlineCache.js'
import { useAuthStore } from './auth.js'

/**
 * 离线可用：点一下把「当前账号能看的未完成通知 + 人员在位状态」下载到本机浏览器，
 * 之后断网也能打开界面只读浏览；联网后刷新会自动更新快照。
 *
 * 明确不做的事：离线不写数据（用户要求：断网时只看）。
 */
const SW_URL = '/sw.js'
/** 快照里最多带多少条通知（防极端情况把浏览器存储塞满） */
const MAX_NOTICES = 300

export const useOfflineStore = defineStore('offline', {
  state: () => ({
    /** 是否已下载到本机 */
    enabled: false,
    /** 快照时间（"yyyy-MM-dd HH:mm"） */
    savedAt: '',
    /** 下载中 */
    saving: false,
    /** 进度文案（例如 "通知 3/12"） */
    progress: '',
    /** 最近一次错误 */
    error: '',
    /** 浏览器是否在线（navigator.onLine，用于顶部提示） */
    online: typeof navigator === 'undefined' ? true : navigator.onLine,
    /** 最近一次请求是否用的快照（用于界面提示"数据是几点的"） */
    servedFromSnapshot: false,
    /** 这次读到的快照是哪一刻的 */
    snapshotStamp: ''
  }),
  getters: {
    /** 断网且本机有快照 → 处于"离线只读"状态 */
    offlineReadable: (s) => !s.online && s.enabled
  },
  actions: {
    account() {
      const auth = useAuthStore()
      return auth.user?.username || 'anon'
    },

    /** 进入应用时调一次：把本机是否已下载过、快照时间读出来 */
    async hydrate() {
      try {
        const snap = await loadSnapshot(this.account())
        if (snap) {
          this.enabled = true
          this.savedAt = snap.savedAt || ''
        } else {
          this.enabled = false
          this.savedAt = ''
        }
      } catch (e) {
        this.enabled = false
      }
      this.bindOnlineWatcher()
    },

    bindOnlineWatcher() {
      if (this._bound || typeof window === 'undefined') return
      this._bound = true
      window.addEventListener('online', () => {
        this.online = true
      })
      window.addEventListener('offline', () => {
        this.online = false
      })
      // 服务器无响应但 navigator.onLine 仍为 true 的情况（内网断了、后端挂了）：
      // 以「这次请求是不是读的快照」为准，比 navigator.onLine 可靠
      window.addEventListener('duty:offline-data', (e) => {
        this.servedFromSnapshot = true
        this.snapshotStamp = e?.detail?.savedAt || this.savedAt
      })
      window.addEventListener('duty:online-data', () => {
        this.servedFromSnapshot = false
      })
    },

    /** 注册 Service Worker（让断网时还能加载界面） */
    async registerShell() {
      if (typeof navigator === 'undefined' || !('serviceWorker' in navigator)) return false
      // 开发模式不注册：vite dev 的页面是逐个模块加载的，缓存下来会让人误以为改了代码没生效
      if (!import.meta.env.PROD) return false
      try {
        const reg = await navigator.serviceWorker.register(SW_URL, { scope: '/' })
        await navigator.serviceWorker.ready
        // 把当前版本用到的 js/css 全下发给 SW 预缓存：断网时这些 chunk 要能命中
        const urls = new Set(['/', '/index.html'])
        // 构建产物清单：包含所有懒加载页面（人员、事项记录…），断网时这些页面才打得开
        try {
          const res = await fetch('/asset-manifest.json', { cache: 'no-store' })
          if (res.ok) {
            const list = await res.json()
            if (Array.isArray(list)) list.forEach((f) => urls.add(`/${String(f).replace(/^\/+/, '')}`))
          }
        } catch (e) {
          /* 没清单（比如开发模式）：退回下面的运行时采样 */
        }
        document.querySelectorAll('script[src], link[rel="stylesheet"][href]').forEach((el) => {
          const v = el.getAttribute('src') || el.getAttribute('href')
          if (v && v.startsWith('/')) urls.add(v)
        })
        performance.getEntriesByType('resource').forEach((e) => {
          try {
            const u = new URL(e.name)
            if (u.origin === location.origin && /\.(js|css|woff2?|png|svg)$/.test(u.pathname)) {
              urls.add(u.pathname)
            }
          } catch (err) {
            /* 忽略无法解析的资源 */
          }
        })
        const target = reg.active || reg.waiting || reg.installing || navigator.serviceWorker.controller
        if (target) target.postMessage({ type: 'PRECACHE', urls: [...urls] })
        return true
      } catch (e) {
        // SW 注册失败不阻断数据快照：至少数据在本地
        return false
      }
    },

    /** 抓一份当前账号的数据快照（未完成通知 + 通知详情 + 人员在位） */
    async collect() {
      const entries = {}
      let unfinished = 0
      let persons = 0

      this.progress = '通知列表…'
      const listKey = requestKey('/api', '/notices', { page: 1, size: MAX_NOTICES, tab: 'all', view: 'full' })
      const list = await noticeApi.list({ page: 1, size: MAX_NOTICES, tab: 'all', view: 'full' })
      entries[listKey] = list
      const all = Array.isArray(list?.items) ? list.items : []
      // 只给"没完成"的存详情：用户明确说离线时主要看未完成的通知
      const unfinishedRows = all.filter((r) => !r.complete && !r.allDone)

      for (let i = 0; i < unfinishedRows.length; i++) {
        const row = unfinishedRows[i]
        this.progress = `通知详情 ${i + 1}/${unfinishedRows.length}`
        try {
          const detail = await noticeApi.detail(row.id)
          entries[requestKey('/api', `/notices/${row.id}`, null)] = detail
          unfinished++
        } catch (e) {
          /* 单条失败跳过，不影响整体 */
        }
      }

      this.progress = '人员名单…'
      try {
        const personsKey = requestKey('/api', '/persons', {})
        entries[personsKey] = await personApi.list({})
      } catch (e) {
        /* 人员名单抓不到不影响通知快照 */
      }

      this.progress = '人员在位状态…'
      try {
        const psKey = requestKey('/api', '/person-status', {})
        entries[psKey] = await personStatusApi.list({})
        const ps = entries[psKey]
        persons = Array.isArray(ps?.items) ? ps.items.length : ps?.total || 0
        const rateKey = requestKey('/api', '/person-status/rate', {})
        entries[rateKey] = await personStatusApi.rate({})
      } catch (e) {
        /* 人员状态抓不到也允许存通知 */
      }

      return { entries, meta: { unfinished, persons, noticesTotal: all.length } }
    },

    /** 点击「离线可用」：装壳 + 存数据 */
    async enable() {
      if (this.saving) return
      this.saving = true
      this.error = ''
      this.progress = '准备中…'
      try {
        await this.registerShell()
        const { entries, meta } = await this.collect()
        const savedAt = nowStamp()
        await saveSnapshot({ account: this.account(), savedAt, entries, meta })
        this.enabled = true
        this.savedAt = savedAt
        this.progress = ''
        return { ok: true, meta }
      } catch (e) {
        this.error = (e && e.message) || '下载失败'
        this.progress = ''
        return { ok: false, message: this.error }
      } finally {
        this.saving = false
      }
    },

    /** 联网后刷新时自动更新快照（静默，不打扰用户） */
    async refreshSilently() {
      if (!this.enabled || this.saving || !this.online) return
      const now = Date.now()
      if (this._lastRefresh && now - this._lastRefresh < 5 * 60 * 1000) return
      this._lastRefresh = now
      try {
        const { entries, meta } = await this.collect()
        const savedAt = nowStamp()
        await saveSnapshot({ account: this.account(), savedAt, entries, meta })
        this.savedAt = savedAt
        this.progress = ''
      } catch (e) {
        this.progress = ''
      }
    },

    /** 取消：清掉本机快照 */
    async disable() {
      try {
        await clearSnapshot(this.account())
      } catch (e) {
        /* 清不掉也让界面回到未启用，避免卡在中间态 */
      }
      this.enabled = false
      this.savedAt = ''
    },

    /**
     * 断网兜底：按请求找快照。
     * 先用精确 key（同样筛选），没有再用去掉查询串的退化 key（筛选变了也至少能看到数据）。
     */
    async lookup(baseURL, url, params) {
      if (!this.enabled) return null
      const snap = await loadSnapshot(this.account())
      if (!snap || !snap.entries) return null
      const key = requestKey(baseURL, url, params)
      if (key in snap.entries) return { data: snap.entries[key], savedAt: snap.savedAt, exact: true }
      const pathKey = pathKeyOf(key)
      for (const k of Object.keys(snap.entries)) {
        if (pathKeyOf(k) === pathKey) {
          return { data: snap.entries[k], savedAt: snap.savedAt, exact: false }
        }
      }
      return null
    }
  }
})

function nowStamp() {
  const d = new Date()
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}
