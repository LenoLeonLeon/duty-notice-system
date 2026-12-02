// 周工作安排（增补 v2 第 24.4 节）显示工具。
// 硬规则：折叠标题与「日期/星期」列**永不出现年份**（11月9日，不是 2026年11月9日），
// 跨年周同样只写「12月29日-1月4日」。日历算术一律走 UTC，避免浏览器时区把日期前后挪一天。

const WEEK_CN = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']
const YMD_RE = /^(\d{4})-(\d{1,2})-(\d{1,2})/

const pad2 = (n) => String(n).padStart(2, '0')

function parts(ymd) {
  const m = String(ymd == null ? '' : ymd).trim().match(YMD_RE)
  if (!m) return null
  const y = +m[1]
  const mo = +m[2]
  const d = +m[3]
  if (mo < 1 || mo > 12 || d < 1 || d > 31) return null
  return { y, mo, d }
}

/** "2026-11-09" → "11月9日"（无年份，月日不补零） */
export function monthDay(ymd) {
  const p = parts(ymd)
  return p ? `${p.mo}月${p.d}日` : ''
}

/** "2026-11-09" → "周一" */
export function weekdayCn(ymd) {
  const p = parts(ymd)
  if (!p) return ''
  return WEEK_CN[new Date(Date.UTC(p.y, p.mo - 1, p.d)).getUTCDay()]
}

/** "2026-11-09" → "11月9日 周一"（无年份） */
export function monthDayWeekday(ymd) {
  const md = monthDay(ymd)
  if (!md) return ''
  const w = weekdayCn(ymd)
  return w ? `${md} ${w}` : md
}

/** weekStart/weekEnd → "11月9日-11月15日"（无年份；跨年周照此格式） */
export function weekRangeText(weekStart, weekEnd) {
  const a = monthDay(weekStart)
  const b = monthDay(weekEnd)
  if (!a && !b) return ''
  if (!b) return a
  if (!a) return b
  return `${a}-${b}`
}

/** 折叠态唯一的一行标题：`11月9日-11月15日 技术组周工作安排` */
export function weekTitle(weekStart, weekEnd) {
  const range = weekRangeText(weekStart, weekEnd)
  return range ? `${range} 技术组周工作安排` : '技术组周工作安排'
}

/**
 * 带年份的区间文字（增补 v2 第 25.1 节）：
 *   同年   "2026年11月9日-11月15日"
 *   跨年   "2026年12月29日-2027年1月4日"
 * 只在后端没给 weekTitle 时兜底用；后端给了就以后端为准，前端不自己拼年份。
 */
export function weekRangeTextWithYear(weekStart, weekEnd) {
  const a = parts(weekStart)
  const b = parts(weekEnd)
  if (!a) return ''
  const left = `${a.y}年${a.mo}月${a.d}日`
  if (!b) return left
  const right = b.y === a.y ? `${b.mo}月${b.d}日` : `${b.y}年${b.mo}月${b.d}日`
  return `${left}-${right}`
}

/** 后端未给 weekTitle 时的兜底标题：`2026年11月9日-11月15日 一部周工作安排` */
export function weekTitleWithYear(weekStart, weekEnd, unitName) {
  const range = weekRangeTextWithYear(weekStart, weekEnd)
  const unit = String(unitName || '').trim()
  const suffix = unit ? `${unit}周工作安排` : '周工作安排'
  return range ? `${range} ${suffix}` : suffix
}

/** "yyyy-MM-dd" + n 天 → "yyyy-MM-dd" */
export function addDaysYmd(ymd, n) {
  const p = parts(ymd)
  if (!p) return ''
  const d = new Date(Date.UTC(p.y, p.mo - 1, p.d) + Number(n || 0) * 86400000)
  return `${d.getUTCFullYear()}-${pad2(d.getUTCMonth() + 1)}-${pad2(d.getUTCDate())}`
}

/** 本机「今天」的 yyyy-MM-dd（与 utils/time.js 的 todayLocalDate 口径一致） */
export function todayYmd() {
  const now = new Date()
  return `${now.getFullYear()}-${pad2(now.getMonth() + 1)}-${pad2(now.getDate())}`
}

/** 本周一 yyyy-MM-dd（周一为一周起点） */
export function thisMondayYmd(base) {
  const start = parts(base) || parts(todayYmd())
  if (!start) return ''
  const t = new Date(Date.UTC(start.y, start.mo - 1, start.d))
  const dow = t.getUTCDay() // 0=周日
  const back = dow === 0 ? 6 : dow - 1
  return addDaysYmd(`${start.y}-${pad2(start.mo)}-${pad2(start.d)}`, -back)
}

/** 该周的 7 天（周一→周日），用于「日期/星期」下拉，杜绝填到别的年份 */
export function weekDays(weekStart) {
  const p = parts(weekStart)
  if (!p) return []
  const base = `${p.y}-${pad2(p.mo)}-${pad2(p.d)}`
  return Array.from({ length: 7 }, (_, i) => addDaysYmd(base, i))
}

/** 排序用：yyyy-MM-dd → 可比较数字 */
export function dayKey(ymd) {
  const p = parts(ymd)
  return p ? p.y * 10000 + p.mo * 100 + p.d : 0
}
