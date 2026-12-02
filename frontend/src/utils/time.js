// 时间工具：后端统一返回 UTC+8 的 "yyyy-MM-dd HH:mm:ss" 字符串字面量。
// 这里一律按「UTC+8 墙上时间」直接取字面量格式化，避免浏览器时区二次换算出错；
// 若拿到带时区的 ISO 字符串（如 ...Z / +08:00），显式换算到 UTC+8。

const pad2 = (n) => String(n).padStart(2, '0')

function fromParts(p) {
  return `${p.y}-${pad2(p.mo)}-${pad2(p.d)}`
}

function instantToUtc8(date) {
  const shifted = new Date(date.getTime() + 8 * 3600 * 1000)
  return {
    y: shifted.getUTCFullYear(),
    mo: shifted.getUTCMonth() + 1,
    d: shifted.getUTCDate(),
    h: shifted.getUTCHours(),
    mi: shifted.getUTCMinutes()
  }
}

/**
 * 解析后端时间，返回 UTC+8 的 {y,mo,d,h,mi}；无法解析返回 null。
 */
export function parseServerTime(value) {
  if (value === null || value === undefined || value === '') return null
  if (value instanceof Date) return isNaN(value.getTime()) ? null : instantToUtc8(value)
  if (typeof value === 'number') {
    const d = new Date(value)
    return isNaN(d.getTime()) ? null : instantToUtc8(d)
  }
  const s = String(value).trim()
  // "yyyy-MM-dd HH:mm:ss" / "yyyy-MM-ddTHH:mm:ss"（无时区 → 视为 UTC+8 字面量）
  let m = s.match(/^(\d{4})-(\d{1,2})-(\d{1,2})[ T](\d{1,2}):(\d{2})(?::(\d{2}))?(?:\.\d+)?$/)
  if (m) {
    return { y: +m[1], mo: +m[2], d: +m[3], h: +m[4], mi: +m[5] }
  }
  m = s.match(/^(\d{4})-(\d{1,2})-(\d{1,2})$/)
  if (m) return { y: +m[1], mo: +m[2], d: +m[3], h: 0, mi: 0 }
  // 带时区的 ISO
  const d = new Date(s)
  if (!isNaN(d.getTime()) && /[zZ]|[+-]\d{2}:?\d{2}$/.test(s)) return instantToUtc8(d)
  if (!isNaN(d.getTime())) return instantToUtc8(d)
  return null
}

/** yyyy-MM-dd HH:mm */
export function formatDateTime(value, fallback = '—') {
  const p = parseServerTime(value)
  if (!p) return value ? String(value) : fallback
  return `${fromParts(p)} ${pad2(p.h)}:${pad2(p.mi)}`
}

/** yyyy-MM-dd */
export function formatDate(value, fallback = '—') {
  const p = parseServerTime(value)
  if (!p) return value ? String(value) : fallback
  return fromParts(p)
}

/** HH:mm */
export function formatTime(value, fallback = '—') {
  const p = parseServerTime(value)
  if (!p) return fallback
  return `${pad2(p.h)}:${pad2(p.mi)}`
}

/** 浏览器本地“今天”的 yyyy-MM-dd（用于前端轻量解析提示） */
export function todayLocalDate() {
  const now = new Date()
  return `${now.getFullYear()}-${pad2(now.getMonth() + 1)}-${pad2(now.getDate())}`
}

/** 当前时刻的 HH:mm:ss（列表“更新于”提示） */
export function nowClock() {
  const now = new Date()
  return `${pad2(now.getHours())}:${pad2(now.getMinutes())}:${pad2(now.getSeconds())}`
}

export { pad2 }
