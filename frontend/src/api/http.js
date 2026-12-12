import axios from 'axios'
import { attachMockAdapter } from './mock.js'

export const TOKEN_KEY = 'duty_token'
export const USER_KEY = 'duty_user'

let unauthorizedHandler = null
/** 由 main.js 注入：401 时清 token 并跳 /login（避免 http ← router 循环依赖） */
export function setUnauthorizedHandler(fn) {
  unauthorizedHandler = fn
}

const http = axios.create({
  // 契约要求：只用相对路径 /api，由 Vite dev proxy 或同源后端承接
  baseURL: '/api',
  timeout: 180000
})

http.interceptors.request.use((config) => {
  const token = localStorage.getItem(TOKEN_KEY)
  if (token) config.headers.Authorization = `Bearer ${token}`
  // 只读留痕：把最终请求 URL（含查询串）记在 window 上，供现场排查/自动化验收核对筛选参数
  if (typeof window !== 'undefined') {
    let qs = ''
    if (config.params && typeof config.params === 'object') {
      const sp = new URLSearchParams()
      Object.entries(config.params).forEach(([k, v]) => {
        if (v === null || v === undefined || v === '') return
        sp.append(k, String(v))
      })
      qs = sp.toString()
    }
    const url = `${config.baseURL || ''}${config.url || ''}${qs ? `?${qs}` : ''}`
  }
  return config
})

http.interceptors.response.use(
  (res) => {
    // 文件下载（responseType:'blob'）：拿不到 {code,...} 信封，返回整个 response
    // 以便调用方读取 Content-Disposition 里的文件名（增补 10.1）
    if (res.config && res.config.responseType === 'blob') return res
    const body = res.data
    // 契约（增补 13.4）：业务结果一律 HTTP 200 + body code，必须按 res.data.code 判断
    if (body && typeof body === 'object' && Object.prototype.hasOwnProperty.call(body, 'code')) {
      if (body.code === 0) {
        //：有真实数据回来 → 通知离线模块「现在是在线状态」
        try { window.dispatchEvent(new Event('duty:online-data')) } catch (e) { /* 忽略 */ }
        return body.data
      }
      const err = new Error(body.message || '请求失败')
      err.code = body.code
      err.payload = body
      // 实测后端把鉴权失败放进业务 code（HTTP 仍是 200）：与 HTTP 401 同等处理
      if (body.code === 401) {
        const hadToken = !!localStorage.getItem(TOKEN_KEY)
        localStorage.removeItem(TOKEN_KEY)
        localStorage.removeItem(USER_KEY)
        if (hadToken && typeof unauthorizedHandler === 'function') unauthorizedHandler()
      }
      return Promise.reject(err)
    }
    return body
  },
  async (error) => {
    const status = error.response?.status
    let body = error.response?.data
    // blob 请求失败时后端仍可能回 JSON：先把它读成文本再解析，避免报 "请求失败" 丢原因
    if (typeof Blob !== 'undefined' && body instanceof Blob) {
      try {
        const text = await body.text()
        try {
          body = JSON.parse(text)
        } catch (e) {
          body = { message: text ? text.slice(0, 200) : '' }
        }
      } catch (e) {
        body = null
      }
    }
    const message =
      (body && (body.message || body.error)) ||
      (status === 404 ? '接口不存在（404），服务端可能尚未部署该功能' : '') ||
      (status ? `请求失败（HTTP ${status}）` : '') ||
      error.message ||
      '网络错误'
    const err = new Error(message)
    err.status = status
    err.code = body && typeof body === 'object' ? body.code : undefined
    err.payload = body
    if (status === 401 || err.code === 401) {
      const hadToken = !!localStorage.getItem(TOKEN_KEY)
      localStorage.removeItem(TOKEN_KEY)
      localStorage.removeItem(USER_KEY)
      if (hadToken && typeof unauthorizedHandler === 'function') unauthorizedHandler()
    }
    //：断网兜底 —— 没有 response（网络层失败）且本机存过快照时，直接用快照返回。
    // 只在「请求完全没有响应」时生效；服务端返回的业务错误不回落，避免掩盖真实问题。
    if (!error.response) {
      const offline = await trySnapshot(error.config)
      if (offline) return offline
    }
    return Promise.reject(err)
  }
)

// ——— 仅用于「后端未就绪时看界面」的本地假数据层（默认关闭）———
// 打开方式：frontend/.env.local 里写 VITE_USE_MOCK=true（或命令行 VITE_USE_MOCK=true npm run dev）。
// 关闭/切回真实接口：删掉该变量或改成 false，重新启动即可（不设即为真实 /api）。
if (String(import.meta.env.VITE_USE_MOCK) === 'true') {
  attachMockAdapter(http)
  // eslint-disable-next-line no-console
  console.warn('[mock] VITE_USE_MOCK=true：所有 /api 请求走本地假数据，未连接后端 8080')
}


/**
 * 从本机快照里取这次请求的数据（仅断网时用）。
 * 命中的会打上 __offline 标记，页面据此提示「这是几点几分的离线快照」。
 */
async function trySnapshot(config) {
  if (!config || !config.url) return null
  try {
    // 延迟 import：只有真断网才加载离线模块，正常使用完全不受影响
    const { useOfflineStore } = await import('../stores/offline.js')
    const store = useOfflineStore()
    const hit = await store.lookup(config.baseURL, config.url, config.params)
    if (!hit) return null
    store.servedFromSnapshot = true
    store.snapshotStamp = hit.savedAt || ''
    try { window.dispatchEvent(new CustomEvent('duty:offline-data', { detail: { savedAt: hit.savedAt } })) } catch (e) { /* 忽略 */ }
    return { ...(hit.data || {}), __offline: true, __offlineSavedAt: hit.savedAt, __offlineExact: hit.exact }
  } catch (e) {
    return null
  }
}

export default http
