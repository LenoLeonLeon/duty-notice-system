/**
 * 时间节点标红判定（增补 v2 第 18.1 / 18.2 节 + 第 31.1 节「只信后端」）。
 *
 * **主口径：后端为唯一裁定者。**
 *   `GET /api/notices`（列表，每个节点）与 `GET /api/notices/{id}`（详情，每个节点）
 *   都带 `nodes[].nodeRedFlag`（布尔），前端**优先一律采信**该字段，自己不再算天数。
 *
 * **兜底口径（仅当后端该字段缺失时，与后端规则逐字一致）**
 *   `nodeRedFlag = 该节点未完成 && (节点日期 − 今天) <= 3 天`
 *   - 按「日期」比，不按时刻比：节点日期 2026-11-14、今天 2026-11-11 → 差 3 天 → 红
 *   - 已过期（差值为负，如 −2 天）同样算红
 *   - 节点已完成 → 不红（增补 v2 第 21 节）
 *   - 通知整体已完成 → 整体不红
 */
export const NODE_RED_DAYS = 3

const DAY_MS = 86400000

/** 后端时间一律是 UTC+8 墙上时间：两边都换算到 UTC+8 的同一把尺子上比较 */
function utc8Now() {
  return new Date(Date.now() + 8 * 3600 * 1000)
}

/** 今天（UTC+8）的 0 点，以 UTC 毫秒表示——只用于「按天」做差，不参与时区换算 */
function utc8TodayStartMs() {
  const s = utc8Now()
  return Date.UTC(s.getUTCFullYear(), s.getUTCMonth(), s.getUTCDate())
}

/**
 * 节点标红判定。
 * @param {object} node 节点对象（`{nodeTime, done, nodeRedFlag}`）
 * @param {object|null} notice 该节点所属通知（列表行/详情体），用于「整体完成则不红」；
 *        省略时只看节点自身（后端已把整体完成算进 nodeRedFlag，兜底才需要它）
 * @returns {boolean}
 */
export function isNodeRed(node, notice) {
  if (!node) return false
  // 1) 后端说了算
  if (typeof node.nodeRedFlag === 'boolean') return node.nodeRedFlag
  // 2) 兜底：整体已完成 → 不红
  if (notice && (notice.complete === true || notice.complete === 1)) return false
  // 3) 兜底：节点已完成 → 不红（含已完成且已逾期）
  if (node.done === true || node.done === 1) return false
  // 4) 兜底：(节点日期 − 今天) <= 3 天，负数（已过期）同样算红
  const p = parseNodeTime(node.nodeTime)
  if (!p) return false
  const nodeDayMs = Date.UTC(p.y, p.mo - 1, p.d)
  const diffDays = Math.round((nodeDayMs - utc8TodayStartMs()) / DAY_MS)
  return diffDays <= NODE_RED_DAYS
}

/** 与 utils/time.js 的 parseServerTime 同口径的精简版（本文件只处理节点时间字符串） */
function parseNodeTime(value) {
  if (value === null || value === undefined || value === '') return null
  const s = String(value).trim()
  const m = s.match(/^(\d{4})-(\d{1,2})-(\d{1,2})[ T](\d{1,2}):(\d{2})(?::(\d{2}))?(?:\.\d+)?$/)
  if (m) return { y: +m[1], mo: +m[2], d: +m[3], h: +m[4], mi: +m[5] }
  const m2 = s.match(/^(\d{4})-(\d{1,2})-(\d{1,2})$/)
  if (m2) return { y: +m2[1], mo: +m2[2], d: +m2[3], h: 0, mi: 0 }
  const d = new Date(s)
  if (isNaN(d.getTime())) return null
  const shifted = new Date(d.getTime() + 8 * 3600 * 1000)
  return {
    y: shifted.getUTCFullYear(),
    mo: shifted.getUTCMonth() + 1,
    d: shifted.getUTCDate(),
    h: shifted.getUTCHours(),
    mi: shifted.getUTCMinutes()
  }
}
