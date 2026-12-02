/**
 * 增补 v2 §48：经常性工作的「周期规则」。
 *
 * 非 DAILY 周期不再让用户选具体日期，改为「周期 → 规则 → 时间」三步：
 * WEEKLY 周几 / MONTHLY 月初·月中·月底 / QUARTERLY 季度初·季度末 /
 * HALFYEARLY 期初·期末 / YEARLY 年初·年末。具体日期由后端按今天解析（§48.3），
 * 这里只放**纯函数**：规则选项、规则文案、本地兜底解析、提交 payload 组装、列表文案。
 * 放在独立模块里，组件与自检脚本共用同一份口径，避免两处各写一遍走偏。
 */

/** 周期 → 规则下拉选项（DAILY 无规则，用时段表达） */
export const RULE_OPTIONS = {
  WEEKLY: [
    { value: 'W1', label: '周一' },
    { value: 'W2', label: '周二' },
    { value: 'W3', label: '周三' },
    { value: 'W4', label: '周四' },
    { value: 'W5', label: '周五' },
    { value: 'W6', label: '周六' },
    { value: 'W7', label: '周日' }
  ],
  MONTHLY: [
    { value: 'M_START', label: '月初' },
    { value: 'M_MID', label: '月中' },
    { value: 'M_END', label: '月底' }
  ],
  QUARTERLY: [
    { value: 'Q_START', label: '季度初' },
    { value: 'Q_END', label: '季度末' }
  ],
  HALFYEARLY: [
    { value: 'H_START', label: '期初' },
    { value: 'H_END', label: '期末' }
  ],
  YEARLY: [
    { value: 'Y_START', label: '年初' },
    { value: 'Y_END', label: '年末' }
  ]
}

/** 规则 → 列表「约定时间」列的文案（契约 §48.5 例：每周三 / 每月月底 / 每年年初）；
 *  文案与后端 RoutineTaskService.RULE_TEXT 逐字一致，后端没给 dueRuleText 时才用这里 */
export const RULE_TEXT = {
  W1: '每周一',
  W2: '每周二',
  W3: '每周三',
  W4: '每周四',
  W5: '每周五',
  W6: '每周六',
  W7: '每周日',
  M_START: '每月月初',
  M_MID: '每月月中',
  M_END: '每月月底',
  Q_START: '每季度初',
  Q_END: '每季度末',
  H_START: '每期初',
  H_END: '每期末',
  Y_START: '每年年初',
  Y_END: '每年年末'
}

/** 弹窗里「规则」这个字段的标签，按周期换 */
export const RULE_FIELD_LABEL = {
  WEEKLY: '周几',
  MONTHLY: '每月规则',
  QUARTERLY: '季度规则',
  HALFYEARLY: '半年规则',
  YEARLY: '每年规则'
}

const WEEKDAY_INDEX = { W1: 1, W2: 2, W3: 3, W4: 4, W5: 5, W6: 6, W7: 7 }

function upper(v) {
  return String(v == null ? '' : v).toUpperCase()
}

function pad2(n) {
  return String(n).padStart(2, '0')
}

/** 周期对应的规则选项；DAILY / 未知周期返回空数组 */
export function ruleOptionsOf(cycle) {
  return RULE_OPTIONS[upper(cycle)] || []
}

/** 该周期是否需要选规则（= 非 DAILY） */
export function needsRule(cycle) {
  return ruleOptionsOf(cycle).length > 0
}

export function ruleFieldLabel(cycle) {
  return RULE_FIELD_LABEL[upper(cycle)] || '规则'
}

/** 规则文案；未知规则返回空串（调用方据此回退旧展示） */
export function ruleTextOf(rule) {
  return RULE_TEXT[upper(rule)] || ''
}

/** 兜底校验：编辑回填时旧记录可能带着不属于当前周期的 dueRule */
export function ruleIsValid(cycle, rule) {
  return ruleOptionsOf(cycle).some((o) => o.value === upper(rule))
}

/** 'HH:mm(:ss)' → 'HH:mm'；认不出就原样返回 */
export function normalizeTime(v) {
  const t = String(v == null ? '' : v)
  return /^\d{2}:\d{2}/.test(t) ? t.slice(0, 5) : t
}

/** 'yyyy-MM-ddTHH:mm:ss' / 'yyyy-MM-dd HH:mm:ss' → 'yyyy-MM-dd' */
export function normalizeDate(v) {
  const s = String(v == null ? '' : v)
  const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(s)
  return m ? `${m[1]}-${m[2]}-${m[3]}` : ''
}

function addDays(d, n) {
  return new Date(d.getFullYear(), d.getMonth(), d.getDate() + n)
}

function isLastDayOfMonth(d) {
  return d.getDate() === new Date(d.getFullYear(), d.getMonth() + 1, 0).getDate()
}

function matchRule(rule, d) {
  const m = d.getMonth() + 1
  const day = d.getDate()
  switch (rule) {
    case 'M_START':
      return day === 1
    case 'M_MID':
      return day === 15
    case 'M_END':
      return isLastDayOfMonth(d)
    case 'Q_START':
      return day === 1 && [1, 4, 7, 10].includes(m)
    case 'Q_END':
      return isLastDayOfMonth(d) && [3, 6, 9, 12].includes(m)
    case 'H_START':
      return day === 1 && (m === 1 || m === 7)
    case 'H_END':
      return (m === 6 && day === 30) || (m === 12 && day === 31)
    case 'Y_START':
      return m === 1 && day === 1
    case 'Y_END':
      return m === 12 && day === 31
    default:
      return false
  }
}

/**
 * 契约 §48.3 的**前端兜底版**：按规则相对「今天」解析下一次日期。
 * 后端返回 dueDateResolved 时以后端为准，这里只在后端未就绪/字段缺失时兜底，
 * 保证「下次：yyyy-MM-dd」这一行不会因为接口版本差异直接消失。
 */
export function resolveNextDate(rule, today = new Date()) {
  const r = upper(rule)
  const start = new Date(today.getFullYear(), today.getMonth(), today.getDate())
  const wd = WEEKDAY_INDEX[r]
  if (wd) {
    const cur = start.getDay() === 0 ? 7 : start.getDay()
    return addDays(start, (wd - cur + 7) % 7)
  }
  if (!RULE_TEXT[r]) return null
  for (let i = 0; i < 400; i++) {
    const d = addDays(start, i)
    if (matchRule(r, d)) return d
  }
  return null
}

export function formatDate(d) {
  if (!d) return ''
  return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`
}

/** 行上的规则（兼容 snake_case 后端） */
export function rowRule(row) {
  if (!row) return ''
  return upper(row.dueRule || row.due_rule || '')
}

/**
 * 列表「约定时间」列主文案：`规则文案 + 时间`（每周三 09:00 / 每月月底 17:00）。
 * 无 dueRule 的旧记录退回原展示（dueDate + dueTime），保证改造前录入的数据不变样。
 */
export function dueLabelOf(row) {
  if (!row) return '—'
  const rule = rowRule(row)
  const time = normalizeTime(row.dueTime != null ? row.dueTime : row.due_time)
  const ruleText = row.dueRuleText || ruleTextOf(rule)
  if (ruleText) return time ? `${ruleText} ${time}` : ruleText
  const date = normalizeDate(row.dueDate != null ? row.dueDate : row.due_date)
  if (date && time) return `${date} ${time}`
  return date || time || '—'
}

/** 列表小字「下次：yyyy-MM-dd」；无规则或解析不出返回空串（不显示小字） */
export function resolvedDateOf(row) {
  if (!row) return ''
  const fromApi = normalizeDate(row.dueDateResolved != null ? row.dueDateResolved : row.due_date_resolved)
  if (fromApi) return fromApi
  const rule = rowRule(row)
  if (!rule) return ''
  return formatDate(resolveNextDate(rule))
}

/**
 * 提交 payload（契约 §48.2 / §48.4）：
 *   DAILY  → period + dueDate + dueTime（保留日历，后端 due_date 仍必填）
 *   其它   → dueRule + dueTime（时分），不再传 dueDate —— 具体日期由后端按规则解析
 */
export function buildRoutinePayload(form = {}) {
  const cycle = upper(form.cycle) || 'DAILY'
  const base = {
    orgId: form.orgId || null,
    title: String(form.title == null ? '' : form.title).trim(),
    content: form.content || '',
    cycle
  }
  const dueTime = normalizeTime(form.dueTime) || null
  if (cycle === 'DAILY') {
    return { ...base, period: form.period || 'AM', dueDate: normalizeDate(form.dueDate) || null, dueTime }
  }
  return { ...base, period: null, dueRule: upper(form.dueRule) || null, dueTime }
}
