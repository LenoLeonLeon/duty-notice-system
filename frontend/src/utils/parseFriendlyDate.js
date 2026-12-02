// 前端轻量时间解析（仅用于录入页的「实时解析预览」）。
// 规则对齐 CONTRACT.md 第 4 节：最终解析以后端 DateParser 为准，这里只做提示。
// 支持：2026.11.20 / 26.11.20 / 2026-11-20 / 11.20 / 11-20 / 11/20 / 11月20日
//       今天 / 明天 / 后天 / 本周五 / 下周三 / 本月底
//       时刻：HH:mm / HH时 / 上午9点 / 下午3点（无时刻 → 当天 23:59:59）

const WEEK_CN = { 一: 1, 二: 2, 三: 3, 四: 4, 五: 5, 六: 6, 日: 7, 天: 7 }
const pad2 = (n) => String(n).padStart(2, '0')

function ymd(date) {
  return { y: date.getFullYear(), m: date.getMonth() + 1, d: date.getDate() }
}

function toYmdString(p) {
  return `${p.y}-${pad2(p.m)}-${pad2(p.d)}`
}

function validDate(y, m, d) {
  if (!(m >= 1 && m <= 12) || !(d >= 1 && d <= 31)) return false
  const dt = new Date(y, m - 1, d)
  return dt.getFullYear() === y && dt.getMonth() === m - 1 && dt.getDate() === d
}

/** 从整串里抽时刻，返回 {h, mi, matched} */
function extractTime(text) {
  const colon = text.match(/(\d{1,2})\s*[:：]\s*(\d{1,2})/)
  if (colon) {
    const h = +colon[1]
    const mi = +colon[2]
    if (h >= 0 && h <= 23 && mi >= 0 && mi <= 59) return { h, mi, matched: true }
  }
  const cn = text.match(/(上午|早上|凌晨|中午|下午|晚上)?\s*(\d{1,2})\s*[点时](?:\s*(\d{1,2})\s*分?)?/)
  if (cn) {
    let h = +cn[2]
    const mi = cn[3] ? +cn[3] : 0
    const prefix = cn[1] || ''
    if (prefix === '下午' || prefix === '晚上') {
      if (h < 12) h += 12
    } else if (prefix === '中午') {
      if (h < 12) h += 12
    } else if (prefix) {
      if (h === 12) h = 0
    }
    if (h >= 0 && h <= 23 && mi >= 0 && mi <= 59) return { h, mi, matched: true }
  }
  return { h: null, mi: null, matched: false }
}

/**
 * @returns {{ok:true,date:string,time:string|null,dateTime:string,display:string,reason:string}
 *          |{ok:false,message:string}}
 */
export function parseFriendlyDate(raw, now = new Date()) {
  if (raw === null || raw === undefined || String(raw).trim() === '') {
    return { ok: false, message: '未填写时间' }
  }
  const text = String(raw).trim()
  const notes = []
  let picked = null // {y,m,d}

  const t = extractTime(text)

  // 1) 相对日
  const rel = text.match(/(今天|今日|明天|明日|后天)/)
  if (rel) {
    const base = new Date(now.getFullYear(), now.getMonth(), now.getDate())
    const off = rel[1].startsWith('今') ? 0 : rel[1].startsWith('明') ? 1 : 2
    base.setDate(base.getDate() + off)
    picked = ymd(base)
    notes.push(rel[1])
  }

  // 2) 本周X / 下周X / 周X
  if (!picked) {
    const wk = text.match(/(本周|这周|本週|下周|下週|周|週)([一二三四五六日天])/)
    if (wk) {
      const target = WEEK_CN[wk[2]]
      const todayIdx = now.getDay() === 0 ? 7 : now.getDay() // 周一=1 … 周日=7
      let delta = target - todayIdx
      const isNext = wk[1] === '下周' || wk[1] === '下週'
      if (isNext) delta += 7
      const base = new Date(now.getFullYear(), now.getMonth(), now.getDate())
      base.setDate(base.getDate() + delta)
      picked = ymd(base)
      notes.push((isNext ? '下' : '本') + '周' + wk[2])
    }
  }

  // 3) 本月底
  if (!picked) {
    if (/本月\s*(底|末)/.test(text)) {
      const last = new Date(now.getFullYear(), now.getMonth() + 1, 0)
      picked = ymd(last)
      notes.push('本月底')
    }
  }

  // 4) 带年份：2026.11.20 / 2026-11-20 / 2026年11月20日
  if (!picked) {
    const m4 = text.match(/(\d{4})\s*[.\-/年]\s*(\d{1,2})\s*[.\-/月]\s*(\d{1,2})\s*[日号]?/)
    if (m4) {
      const y = +m4[1]
      const mo = +m4[2]
      const d = +m4[3]
      if (validDate(y, mo, d)) picked = { y, m: mo, d }
      else return { ok: false, message: `日期不合法：${m4[0]}` }
    }
  }

  // 5) 两位年份：26.11.20
  if (!picked) {
    const m2 = text.match(/(\d{2})\s*[.\-/]\s*(\d{1,2})\s*[.\-/]\s*(\d{1,2})/)
    if (m2) {
      const y = 2000 + +m2[1]
      const mo = +m2[2]
      const d = +m2[3]
      if (validDate(y, mo, d)) picked = { y, m: mo, d }
      else return { ok: false, message: `日期不合法：${m2[0]}` }
    }
  }

  // 6) 无年份：11.20 / 11-20 / 11/20 / 11月20日
  if (!picked) {
    const m3 = text.match(/(\d{1,2})\s*[.\-/月]\s*(\d{1,2})\s*[日号]?/)
    if (m3) {
      const mo = +m3[1]
      const d = +m3[2]
      const y = now.getFullYear()
      if (validDate(y, mo, d)) {
        picked = { y, m: mo, d }
        notes.push('今年')
      } else {
        return { ok: false, message: `日期不合法：${m3[0]}` }
      }
    }
  }

  if (!picked) {
    const at = text.search(/\d/)
    const where = at >= 0 ? `（第 ${at + 1} 个字符起）` : ''
    return {
      ok: false,
      message: `无法识别${where}：可写 2026.11.20 / 11.20 / 11月20日 / 今天 / 本周五 / 下周三 / 本月底`
    }
  }

  const dateStr = toYmdString(picked)
  if (!t.matched) notes.push('未写时刻按 23:59')
  const timeStr = t.matched ? `${pad2(t.h)}:${pad2(t.mi)}` : '23:59'
  const display = `${dateStr} ${timeStr}`
  return {
    ok: true,
    date: dateStr,
    time: t.matched ? timeStr : null,
    // 提交给后端的 nodeTime（契约第 6 节 nodes[].nodeTime，格式 yyyy-MM-dd HH:mm:ss）
    dateTime: `${dateStr} ${timeStr}:00`,
    display,
    reason: notes.length ? notes.join('，') : '按字面'
  }
}
