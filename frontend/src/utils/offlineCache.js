/**
 * 离线数据快照（IndexedDB）。
 *
 * 设计口径：
 * - **按账号**存一份，一个电脑通常只登录一个账号，所以 key 直接用 username；
 * - 内容是「请求 URL → 接口返回的 data」的映射：断网时前端按同样的 URL 去查，
 *   查得到就用快照（并在界面上标注是几点的快照），查不到就老实报离线不可用；
 * - 只存**读**接口，离线不支持写（用户明确：断网时只看，不改数据）。
 */
const DB_NAME = 'duty-offline'
const DB_VERSION = 1
const STORE = 'snapshots'

function openDb() {
  return new Promise((resolve, reject) => {
    if (typeof indexedDB === 'undefined') {
      reject(new Error('当前浏览器不支持离线缓存（IndexedDB 不可用）'))
      return
    }
    const req = indexedDB.open(DB_NAME, DB_VERSION)
    req.onupgradeneeded = () => {
      const db = req.result
      if (!db.objectStoreNames.contains(STORE)) db.createObjectStore(STORE, { keyPath: 'account' })
    }
    req.onsuccess = () => resolve(req.result)
    req.onerror = () => reject(req.error || new Error('打开本地数据库失败'))
  })
}

/**
 * 存快照。
 * @param {{account:string, savedAt:string, entries:Record<string, unknown>, meta?:object}} snapshot
 */
export async function saveSnapshot(snapshot) {
  const db = await openDb()
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE, 'readwrite')
    tx.objectStore(STORE).put(snapshot)
    tx.oncomplete = () => {
      db.close()
      resolve(true)
    }
    tx.onerror = () => {
      db.close()
      reject(tx.error || new Error('写入本地快照失败'))
    }
  })
}

/** 读某个账号的快照；没有就返回 null */
export async function loadSnapshot(account) {
  const db = await openDb()
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE, 'readonly')
    const req = tx.objectStore(STORE).get(account)
    req.onsuccess = () => {
      db.close()
      resolve(req.result || null)
    }
    req.onerror = () => {
      db.close()
      reject(req.error || new Error('读取本地快照失败'))
    }
  })
}

/** 删掉某个账号的快照（取消离线可用） */
export async function clearSnapshot(account) {
  const db = await openDb()
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE, 'readwrite')
    tx.objectStore(STORE).delete(account)
    tx.oncomplete = () => {
      db.close()
      resolve(true)
    }
    tx.onerror = () => {
      db.close()
      reject(tx.error || new Error('清除本地快照失败'))
    }
  })
}

/** 把请求（baseURL + url + params）拼成稳定的 key，供读写快照时对齐 */
export function requestKey(baseURL, url, params) {
  let qs = ''
  if (params && typeof params === 'object') {
    const sp = new URLSearchParams()
    Object.keys(params)
      .sort()
      .forEach((k) => {
        const v = params[k]
        if (v === null || v === undefined || v === '') return
        if (Array.isArray(v)) v.forEach((x) => sp.append(k, String(x)))
        else sp.append(k, String(v))
      })
    qs = sp.toString()
  }
  return `GET ${baseURL || ''}${url || ''}${qs ? `?${qs}` : ''}`
}

/** 去掉查询串的退化 key：筛选条件变了但路径相同，用它兜底免得空白一片 */
export function pathKeyOf(key) {
  const i = key.indexOf('?')
  return i < 0 ? key : key.slice(0, i)
}
