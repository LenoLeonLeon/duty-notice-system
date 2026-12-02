/**
 * 人员管理（CONTRACT-ADDENDUM-v2 第 37 节）共用：列定义、固定选项、localStorage 小工具、
 * 以及「后端未就绪时的本地兜底存储」。
 *
 * 兜底的必要性：§37.4 的接口由另一个 Agent 稍后实现。接口 404/500/网络不通时页面不能白屏，
 * 也不能只是空表（那样「列设置记忆 / 自定义列取值 / 整行配色」全都无法验收）。
 * 因此这里提供一份纯本机（localStorage）的兜底数据层：只在接口不可用时启用，
 * 页面会挂一条横幅明确说明「当前为本地兜底数据，仅存本机浏览器」。
 */

/** 组织（与后端种子一致：1 中心 / 2 一部 / 3 二部 / 4 技术组） */
export const UNIT_OPTIONS = [
  { id: 1, name: '中心' },
  { id: 2, name: '一部' },
  { id: 3, name: '二部' },
  { id: 4, name: '技术组' }
]

/** 在位状态枚举（§37.3） */
export const STATUS_STATES = ['在位', '请假', '出差', '学习', '住院', '其他']

/**
 * §42 人员类别：MANAGER 管理人员 / STAFF 基层员工 / NONE 未分类。
 * NONE 只作为「筛选参数」与「下拉取值」存在，后端不落库（未分类一律存 null）。
 */
export const PERSON_TYPE_OPTIONS = [
  { value: 'MANAGER', label: '管理人员' },
  { value: 'STAFF', label: '基层员工' },
  { value: 'NONE', label: '未分类' }
]

/** 顶部「人员类别」筛选：全部 + 三档（空值＝不筛） */
export const PERSON_TYPE_FILTER_OPTIONS = [
  { value: '', label: '全部' },
  ...PERSON_TYPE_OPTIONS
]

/**
 * §42.3：「人员类别」列文案。
 * 后端 personTypeText 是权威值；为空或「未分类」时统一显示「—」（契约要求 管理人员/基层员工/—）。
 */
export function personTypeTextOf(row) {
  if (!row) return '—'
  const text = row.personTypeText ?? row.person_type_text ?? ''
  const code = String(row.personType ?? row.person_type ?? '').toUpperCase()
  if (text === '管理人员' || code === 'MANAGER') return '管理人员'
  if (text === '基层员工' || code === 'STAFF') return '基层员工'
  return '—'
}

/**
 * 固定列（顺序严格按 §37.2）。
 * key 为后端 JSON 的 camelCase 字段名，snake 为同一字段的 snake_case 写法
 * —— 后端 §37 还没实现，返回驼峰还是下划线未定，读取时两者都认，写入统一用驼峰。
 * width 明确给出：列多时靠总宽超出容器触发表格内部横向滚动（§37.5）。
 */
export const FIXED_COLUMNS = [
  { key: 'seq', snake: 'seq', label: '序号', width: 92, align: 'center', pin: 'pin-1' },
  { key: 'idCard', snake: 'id_card', label: '证件号', width: 245 },
  { key: 'name', snake: 'name', label: '姓名', width: 132, pin: 'pin-2' },
  { key: 'position', snake: 'position', label: '部职别', width: 140 },
  // §42.3：人员类别列紧跟在「部职别」之后，纳入列设置且默认显示
  { key: 'personType', snake: 'person_type', label: '人员类别', width: 130, align: 'center' },
  { key: 'gender', snake: 'gender', label: '性别', width: 90, align: 'center' },
  { key: 'politics', snake: 'politics', label: '政治面貌', width: 130 },
  { key: 'nativePlace', snake: 'native_place', label: '籍贯', width: 140 },
  { key: 'nation', snake: 'nation', label: '民族', width: 100 },
  { key: 'birthMonth', snake: 'birth_month', label: '出生年月', width: 140 },
  { key: 'partyJoin', snake: 'party_join', label: '参加工作时间', width: 178 },
  { key: 'education', snake: 'education', label: '文化程度', width: 130 },
  { key: 'rankGrade', snake: 'rank_grade', label: '职级', width: 140 },
  { key: 'dutyLevel', snake: 'duty_level', label: '职务层级', width: 140 },
  { key: 'treatment', snake: 'treatment', label: '待遇级别及时间', width: 220 },
  { key: 'school', snake: 'school', label: '毕业院校', width: 200 },
  { key: 'remark', snake: 'remark', label: '备注', width: 240 }
]

/** 新增/编辑弹层里的字段（跳过只读的序号列；人员类别是下拉，单独渲染，不走文本输入） */
export const EDITABLE_FIXED_COLUMNS = FIXED_COLUMNS.filter((c) => c.key !== 'seq' && c.key !== 'personType')

/**
 * §39：人员信息里同步显示的在位状态列（只读，数据来自 person.status，改动仍走「人员在位状态」）。
 * displayOnly=true 表示不参与导出/导入表头，也不可编辑，仅界面展示。
 */
export const STATUS_COLUMNS = [
  { key: 'stCategory', label: '当前状态', width: 176, displayOnly: true, defaultVisible: true },
  { key: 'stLocation', label: '在外地点', width: 150, displayOnly: true, defaultVisible: true },
  { key: 'stLeave', label: '离队时间', width: 190, displayOnly: true, defaultVisible: true },
  { key: 'stReturn', label: '归队时间', width: 190, displayOnly: true, defaultVisible: true },
  { key: 'stManager', label: '管理责任人', width: 140, displayOnly: true, defaultVisible: false },
  { key: 'stPhone', label: '联系电话', width: 150, displayOnly: true, defaultVisible: false }
]

const LOCAL_PREFIX = 'personnel.local.v1.'

export function lsGet(key, fallback) {
  try {
    const raw = localStorage.getItem(key)
    if (!raw) return fallback
    return JSON.parse(raw)
  } catch (e) {
    return fallback
  }
}

export function lsSet(key, value) {
  try {
    localStorage.setItem(key, JSON.stringify(value))
    return true
  } catch (e) {
    return false
  }
}

export function lsRemove(key) {
  try {
    localStorage.removeItem(key)
    return true
  } catch (e) {
    return false
  }
}

/** 列显隐记忆 key：按「账号 + 单位维度」分开记（§37.2 / 任务要求） */
export function columnVisibleKey(username, orgKey) {
  return `personnel.cols.v1.${username || 'anon'}.${orgKey === null || orgKey === undefined || orgKey === '' ? 'all' : orgKey}`
}

/** 取列显隐的「隐藏集合」；新加的列不在隐藏集合里 → 默认可见 */
export function loadHiddenColumns(username, orgKey) {
  const v = lsGet(columnVisibleKey(username, orgKey), null)
  return Array.isArray(v) ? v : []
}

export function saveHiddenColumns(username, orgKey, hidden) {
  lsSet(columnVisibleKey(username, orgKey), hidden)
}

/**
 * §47.3 列顺序记忆：按账号（不分单位维度）记一列 key 数组。
 * 存的是「用户调整过的先后」，没出现过的 key（新增列）在应用时排到末尾。
 */
export function columnOrderKey(username) {
  return `personnel.cols.order.v1.${username || 'anon'}`
}

export function loadColumnOrder(username) {
  const v = lsGet(columnOrderKey(username), null)
  return Array.isArray(v) ? v.filter((k) => typeof k === 'string' && k) : []
}

export function saveColumnOrder(username, order) {
  lsSet(columnOrderKey(username), Array.isArray(order) ? order : [])
}

/** 用组织名找 id（兜底，接口不可用时也要能显示中心/部门名） */
export function orgNameOf(orgId) {
  const hit = UNIT_OPTIONS.find((o) => Number(o.id) === Number(orgId))
  return hit ? hit.name : ''
}

export function orgIdOf(orgName) {
  const hit = UNIT_OPTIONS.find((o) => o.name === orgName)
  return hit ? hit.id : null
}

/* ————————————————— 本地兜底数据层 ————————————————— */

const KEY_PERSONS = `${LOCAL_PREFIX}persons`
const KEY_STATUSES = `${LOCAL_PREFIX}statuses`
const KEY_COLUMNS = `${LOCAL_PREFIX}columns`

function uid(prefix) {
  return `${prefix}-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 7)}`
}

export function nowText() {
  const d = new Date()
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}:${p(
    d.getSeconds()
  )}`
}

export function todayText(offsetDays = 0) {
  const d = new Date()
  d.setDate(d.getDate() + offsetDays)
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}

export const localStore = {
  persons: () => lsGet(KEY_PERSONS, []),
  savePersons: (rows) => lsSet(KEY_PERSONS, rows),
  statuses: () => lsGet(KEY_STATUSES, []),
  saveStatuses: (rows) => lsSet(KEY_STATUSES, rows),
  customColumns: () => lsGet(KEY_COLUMNS, []),
  saveCustomColumns: (cols) => lsSet(KEY_COLUMNS, cols),
  /** 一次性把三类兜底数据都清掉（页面「清空本地兜底数据」按钮用） */
  clearAll() {
    lsRemove(KEY_PERSONS)
    lsRemove(KEY_STATUSES)
    lsRemove(KEY_COLUMNS)
  },
  newId: uid
}

/** 兜底模式下的新建人员（字段与后端 §37.2 person 表对齐，自定义列值放 extra） */
export function localCreatePerson(payload) {
  const rows = localStore.persons()
  const row = {
    ...payload,
    id: uid('lp'),
    seq: rows.length + 1,
    extras: { ...(payload.extras || {}) },
    createdAt: nowText(),
    updatedAt: nowText()
  }
  rows.push(row)
  localStore.savePersons(rows)
  return row
}

/** 兜底模式下按 id_card 做 upsert（导入同样的口径，§37.2） */
export function localUpsertPerson(payload) {
  const rows = localStore.persons()
  const idx = payload.idCard ? rows.findIndex((r) => String(r.idCard || '') === String(payload.idCard)) : -1
  if (idx >= 0) {
    rows[idx] = { ...rows[idx], ...payload, extras: { ...(rows[idx].extras || {}), ...(payload.extras || {}) }, updatedAt: nowText() }
    localStore.savePersons(rows)
    return { row: rows[idx], created: false }
  }
  return { row: localCreatePerson(payload), created: true }
}

export function localUpdatePerson(id, payload) {
  const rows = localStore.persons()
  const idx = rows.findIndex((r) => String(r.id) === String(id))
  if (idx < 0) return null
  rows[idx] = { ...rows[idx], ...payload, extras: { ...(rows[idx].extras || {}), ...(payload.extras || {}) }, updatedAt: nowText() }
  localStore.savePersons(rows)
  return rows[idx]
}

export function localDeletePerson(id) {
  localStore.savePersons(localStore.persons().filter((r) => String(r.id) !== String(id)))
}

export function localCreateStatus(payload) {
  const rows = localStore.statuses()
  const row = { ...payload, id: uid('ls'), createdAt: nowText(), updatedAt: nowText() }
  rows.push(row)
  localStore.saveStatuses(rows)
  return row
}

export function localUpdateStatus(id, payload) {
  const rows = localStore.statuses()
  const idx = rows.findIndex((r) => String(r.id) === String(id))
  if (idx < 0) return null
  rows[idx] = { ...rows[idx], ...payload, updatedAt: nowText() }
  localStore.saveStatuses(rows)
  return rows[idx]
}

export function localDeleteStatus(id) {
  localStore.saveStatuses(localStore.statuses().filter((r) => String(r.id) !== String(id)))
}

/** 新增自定义列的 col_key：稳定、可导出、不依赖中文拼音库 */
export function makeColKey(label, existingKeys) {
  const base = `c_${String(label || '')
    .trim()
    .replace(/[^\w\u4e00-\u9fa5]/g, '')
    .slice(0, 12)}`
  let key = base || 'c_col'
  let i = 2
  const taken = new Set(existingKeys || [])
  while (taken.has(key)) {
    key = `${base}_${i++}`
  }
  return key
}

/**
 * CSV 兜底导出（后端 /api/persons/export、/api/person-status/export 就绪前用）。
 * 与 §10.1 同口径：UTF-8 + BOM、\r\n、含逗号/引号/换行的字段加双引号。
 */
export function buildCsvBlob(headers, rows) {
  const esc = (v) => {
    const s = v === null || v === undefined ? '' : String(v)
    return /[",\r\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s
  }
  const lines = [headers.map(esc).join(','), ...rows.map((r) => r.map(esc).join(','))]
  const text = `\uFEFF${lines.join('\r\n')}\r\n`
  return new Blob([text], { type: 'text/csv;charset=utf-8' })
}

/* ————————————————— §38 人员在位状态（选人 + 新字段 + 类型筛选 + 按姓名导入） ————————————————— */

/**
 * §38.2 在外类型：category（在位/不在位）**由 type_code 推导**，不需要用户再选一次。
 * 分组顺序与契约表格一致：在位＝出差/借调；不在位＝探亲休假/学习培训/住院。
 */
export const STATUS_TYPE_GROUPS = [
  { category: 'IN_PLACE', label: '在位', types: [{ code: 'TRIP', label: '出差' }, { code: 'SECONDMENT', label: '借调' }] },
  {
    category: 'ABSENT',
    label: '不在位',
    types: [{ code: 'LEAVE', label: '探亲休假' }, { code: 'TRAINING', label: '学习培训' }, { code: 'HOSPITAL', label: '住院' }]
  }
]

/** 五种类型打平，附带 category/categoryLabel，供下拉、筛选、导入识别共用 */
export const STATUS_TYPES = STATUS_TYPE_GROUPS.flatMap((g) =>
  g.types.map((t) => ({ ...t, category: g.category, categoryLabel: g.label }))
)

/** 顶部「分类」筛选：全部 / 在位 / 不在位 */
export const STATUS_CATEGORY_OPTIONS = [
  { value: 'IN_PLACE', label: '在位' },
  { value: 'ABSENT', label: '不在位' }
]

/** 导入/导出表头（§38.5，按列名匹配、顺序可乱） */
export const STATUS_IMPORT_HEADERS = [
  '姓名',
  '在外类型',
  '在外地点',
  '具体原因',
  '离队时间',
  '归队时间',
  '联系电话',
  '管理责任人',
  '备注'
]

/** 导入时类型列的中文/枚举都要认（后端升级前后、手工填表都能对上） */
export function typeCodeOf(text) {
  const v = String(text || '').trim()
  if (!v) return ''
  const byCode = STATUS_TYPES.find((t) => t.code === v.toUpperCase())
  if (byCode) return byCode.code
  const byLabel = STATUS_TYPES.find((t) => t.label === v)
  return byLabel ? byLabel.code : ''
}

/** type_code → category（选中类型即自动确定分类） */
export function categoryOfType(code) {
  const hit = STATUS_TYPES.find((t) => t.code === code)
  return hit ? hit.category : ''
}

/** type_code → 中文类型名 */
export function typeLabelOf(code) {
  const hit = STATUS_TYPES.find((t) => t.code === code)
  return hit ? hit.label : ''
}

/** category → 中文（IN_PLACE 在位 / ABSENT 不在位） */
export function categoryLabelOf(category) {
  const v = String(category || '')
  if (v === 'IN_PLACE') return '在位'
  if (v === 'ABSENT') return '不在位'
  return ''
}

/**
 * CSV 文本 → 二维数组（§38.5 导入兜底用；接口未就绪时前端自己解析）。
 * 处理 UTF-8 BOM、CRLF、双引号转义、字段内换行。
 */
export function parseCsvText(text) {
  const src = String(text || '').replace(/^\uFEFF/, '')
  const rows = []
  let row = []
  let cell = ''
  let quoted = false
  for (let i = 0; i < src.length; i += 1) {
    const ch = src[i]
    if (quoted) {
      if (ch === '"') {
        if (src[i + 1] === '"') {
          cell += '"'
          i += 1
        } else {
          quoted = false
        }
      } else {
        cell += ch
      }
      continue
    }
    if (ch === '"') {
      quoted = true
    } else if (ch === ',') {
      row.push(cell)
      cell = ''
    } else if (ch === '\n') {
      row.push(cell)
      rows.push(row)
      row = []
      cell = ''
    } else if (ch !== '\r') {
      cell += ch
    }
  }
  if (cell !== '' || row.length) {
    row.push(cell)
    rows.push(row)
  }
  return rows.filter((r) => r.some((c) => String(c).trim() !== ''))
}
