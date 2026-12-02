/* eslint-disable */
// ⚠️ 本地假数据层（MOCK）——只在 VITE_USE_MOCK=true 时挂载，默认不生效。
// 目的：后端未起来时也能看/验收前端页面与交互。
// 字段名严格照抄 CONTRACT.md 第 6 节的 NoticeListItem 与各接口请求体，不含任何自创字段。
// 切回真实接口：删掉 frontend/.env.local 里的 VITE_USE_MOCK 或设为 false。

import { formatDate, resolveNextDate, ruleTextOf } from '../utils/routineRule.js'

const PAD = (n) => String(n).padStart(2, '0')

function fmt(d) {
  return `${d.getFullYear()}-${PAD(d.getMonth() + 1)}-${PAD(d.getDate())} ${PAD(d.getHours())}:${PAD(
    d.getMinutes()
  )}:${PAD(d.getSeconds())}`
}
function shift(days, hour = 23, minute = 59) {
  const d = new Date()
  d.setDate(d.getDate() + days)
  d.setHours(hour, minute, 59, 0)
  return d
}

const ORGS = [
  { id: 1, name: '中心', level: 2, parentId: null, sortNo: 1 },
  { id: 2, name: '一部', level: 3, parentId: 1, sortNo: 1 },
  { id: 3, name: '二部', level: 3, parentId: 1, sortNo: 2 },
  { id: 4, name: '技术组', level: 3, parentId: 1, sortNo: 3 }
]

const USERS = [
  { id: 1, username: 'admin', displayName: '管理员', role: 'ADMIN', orgId: null, enabled: true },
  { id: 2, username: 'yuser', displayName: '中心值班员', role: 'HQ', orgId: 1, enabled: true },
  { id: 3, username: 'l1user', displayName: '一部值班员', role: 'DEPT', orgId: 2, enabled: true },
  { id: 4, username: 'l2user', displayName: '二部值班员', role: 'DEPT', orgId: 3, enabled: false },
  { id: 5, username: 'juser', displayName: '技术组值班员', role: 'DEPT', orgId: 4, enabled: true },
  // 增补 v2 第 31.4 节：只读访客
  { id: 6, username: 'vuser', displayName: '[v31]访客测试', role: 'GUEST', orgId: 1, enabled: true }
]

const ROLE_BY_USERNAME = {
  admin: { id: 1, username: 'admin', displayName: '管理员', role: 'ADMIN', orgId: null, orgName: '' },
  yuser: { id: 2, username: 'yuser', displayName: '中心值班员', role: 'HQ', orgId: 1, orgName: '中心' },
  l1user: { id: 3, username: 'l1user', displayName: '一部值班员', role: 'DEPT', orgId: 2, orgName: '一部' },
  l2user: { id: 4, username: 'l2user', displayName: '二部值班员', role: 'DEPT', orgId: 3, orgName: '二部' },
  juser: { id: 5, username: 'juser', displayName: '技术组值班员', role: 'DEPT', orgId: 4, orgName: '技术组' },
  vuser: { id: 6, username: 'vuser', displayName: '[v31]访客测试', role: 'GUEST', orgId: 1, orgName: '中心' }
}

const STATUS_TEXT = { UNVIEWED: '未查看', VIEWED: '已查看', ACCEPTED: '已受理', DONE: '已完成' }

let nextNoticeId = 100
let nextNodeId = 500
let nextPlanId = 20
let nextItemId = 200

// ——— 增补 v2 第 25 节：备注 / 置顶 / 提醒 / 公共勤务 / 排班表（mock 侧状态，仅内存） ———
/** noticeId → { userId: content } */
const REMARKS = new Map()
/** `${userId}:${noticeId}` 置顶集合 */
const PINS = new Set()
/** `${userId}:${noticeId}` → remindAt("yyyy-MM-dd HH:mm") */
const REMINDERS = new Map()
/** 已弹过的提醒 key（模拟后端 fired=1） */
const FIRED = new Set()

const pinKey = (nid) => `${currentUser().id}:${nid}`
const reminderKey = (nid) => `${currentUser().id}:${nid}`

/** 带年份的周标题：同年 2026年11月9日-11月15日；跨年 2026年12月29日-2027年1月4日 */
function mockWeekTitle(weekStart) {
  const [y, mo, d] = String(weekStart).split('-').map(Number)
  const end = addDaysMock(weekStart, 6)
  const [ey, emo, ed] = end.split('-').map(Number)
  const left = `${y}年${mo}月${d}日`
  const right = ey === y ? `${emo}月${ed}日` : `${ey}年${emo}月${ed}日`
  return `${left}-${right}`
}
function mockWeekSummary(p) {
  const weekTitle = mockWeekTitle(p.weekStart)
  return {
    id: p.id,
    weekStart: p.weekStart,
    weekEnd: p.weekEnd,
    weekTitle,
    title: `${weekTitle} 周工作安排`,
    orgName: currentUser().orgName || '',
    itemCount: p.items.length
  }
}

// 公共勤务共享表：预置几行（不同 owner，用来验证「别人的行操作列显示 —」）
const DUTY_STATS = [
  { id: 1, ownerUserId: 2, ownerName: '中心值班员', unit: '一部', dutyType: '纪律监督员', person: '张三', timeText: '11月9日 上午', note: '大门岗' },
  { id: 2, ownerUserId: 3, ownerName: '一部值班员', unit: '一部', dutyType: '大型勤务', person: '李四', timeText: '11月10日', note: '' },
  { id: 3, ownerUserId: 5, ownerName: '技术组值班员', unit: '技术组', dutyType: '文体教员', person: '王五', timeText: '11月11日 下午', note: '体能训练' }
]
let nextDutyId = 3

// ——— 增补 v2 第 26 节：参会任务统计表（技术组专属，按组织隔离 → mock 里全员共用一份） ———
const ATTEND_PERSONS = [
  { id: 1, name: '张三', sortNo: 1, deleted: 0 },
  { id: 2, name: '李四', sortNo: 2, deleted: 0 },
  { id: 3, name: '王五', sortNo: 3, deleted: 0 }
]
const ATTEND_RECORDS = [
  { id: 1, personId: 3, personName: '王五', startDate: '2026-11-10', endDate: '2026-11-10', type: 'MEETING', content: '应急会' },
  { id: 2, personId: 2, personName: '李四', startDate: '2026-11-11', endDate: '2026-11-11', type: 'TASK', content: '通信线路检修' },
  { id: 3, personId: 1, personName: '张三', startDate: '2026-11-12', endDate: '2026-11-12', type: 'MEETING', content: '理论学习' }
]
let nextAttendPersonId = 3
let nextAttendRecordId = 3

/** 参会表查询：dates 由 minDate→maxDate 逐日连续（26.3），无数据时 dates:[] */
function attendView(query) {
  const kw = String(query.keyword || '').trim()
  let records = ATTEND_RECORDS.slice()
  if (query.type) records = records.filter((r) => r.type === query.type)
  if (kw) records = records.filter((r) => r.personName.includes(kw) || r.content.includes(kw))
  let persons = ATTEND_PERSONS.filter((p) => !p.deleted).sort((a, b) => (a.sortNo || 0) - (b.sortNo || 0))
  // keyword 只过滤记录（姓名或内容），persons 仍是全名单 —— 与真实后端一致
  if (query.onlyWithRecords === 'true' || query.onlyWithRecords === true) {
    const ids = new Set(records.map((r) => r.personId))
    persons = persons.filter((p) => ids.has(p.id))
  }
  let dates = []
  let minDate = ''
  let maxDate = ''
  if (records.length) {
    const all = records.flatMap((r) => [r.startDate, r.endDate || r.startDate]).sort()
    minDate = all[0]
    maxDate = all[all.length - 1]
    let cur = minDate
    while (cur <= maxDate && dates.length < 400) {
      dates.push(cur)
      cur = addDaysMock(cur, 1)
    }
  }
  return {
    persons: persons.map((p) => ({ id: p.id, name: p.name, sortNo: p.sortNo })),
    dates,
    records,
    minDate,
    maxDate
  }
}

/** 参会表导出：一行一人，首日写内容、其余写「（续）」（26.6）。mock 只回文本 blob 验证下载链路 */
function attendExportName(v) {
  return `参会任务统计表-${v.minDate}-${v.maxDate}.xlsx`
}

/** 参会记录新增/修改（26.3）：personId/startDate/endDate/type/content，end>=start */
function mockAttendSave(body, id) {
  const p = body || {}
  const person = ATTEND_PERSONS.find((x) => x.id === Number(p.personId) && !x.deleted)
  if (!person) return { status: 200, payload: { code: 400, message: '所选人员不在名单里', data: null } }
  if (!/^\d{4}-\d{2}-\d{2}$/.test(String(p.startDate || ''))) {
    return { status: 200, payload: { code: 400, message: '开始日期格式应为 yyyy-MM-dd', data: null } }
  }
  const endDate = p.endDate || p.startDate
  if (String(endDate) < String(p.startDate)) {
    return { status: 200, payload: { code: 400, message: '结束日期不能早于开始日期', data: null } }
  }
  if (!String(p.content || '').trim()) {
    return { status: 200, payload: { code: 400, message: '内容不能为空', data: null } }
  }
  const type = p.type === 'TASK' ? 'TASK' : 'MEETING'
  if (id) {
    const row = ATTEND_RECORDS.find((r) => r.id === id)
    if (!row) return { status: 200, payload: { code: 404, message: '该记录不存在', data: null } }
    Object.assign(row, {
      personId: person.id,
      personName: person.name,
      startDate: p.startDate,
      endDate,
      type,
      content: String(p.content).trim()
    })
    return { status: 200, payload: { code: 0, message: 'ok', data: row } }
  }
  const row = {
    id: ++nextAttendRecordId,
    personId: person.id,
    personName: person.name,
    startDate: p.startDate,
    endDate,
    type,
    content: String(p.content).trim()
  }
  ATTEND_RECORDS.push(row)
  return { status: 200, payload: { code: 0, message: 'ok', data: row } }
}

function addDaysMock(ymd, n) {
  const [y, mo, d] = String(ymd).split('-').map(Number)
  const dt = new Date(y, mo - 1, d + n)
  return `${dt.getFullYear()}-${PAD(dt.getMonth() + 1)}-${PAD(dt.getDate())}`
}
function mondayMock(ymd) {
  const [y, mo, d] = String(ymd).split('-').map(Number)
  const dt = new Date(y, mo - 1, d)
  const dow = dt.getDay()
  return addDaysMock(ymd, -(dow === 0 ? 6 : dow - 1))
}
function byItemOrder(a, b) {
  if (a.workDate !== b.workDate) return a.workDate < b.workDate ? -1 : 1
  if (a.period !== b.period) return a.period === '上午' ? -1 : 1
  return (a.sortNo || 0) - (b.sortNo || 0)
}

const TODAY_YMD = PAD(new Date().getFullYear()) + '-' + PAD(new Date().getMonth() + 1) + '-' + PAD(new Date().getDate())
const THIS_MONDAY = mondayMock(TODAY_YMD)

// 周工作安排假数据：含一个跨年周（12月29日-1月4日），用于验证「折叠标题永不出现年份」
const WEEK_PLANS = [
  {
    id: 11,
    weekStart: THIS_MONDAY,
    weekEnd: addDaysMock(THIS_MONDAY, 6),
    items: [
      { id: 201, workDate: THIS_MONDAY, period: '上午', content: '值班电台与通信设备例行检查', person: '张三', sortNo: 1 },
      { id: 202, workDate: THIS_MONDAY, period: '下午', content: '冬季装备换季保养', person: '李四', sortNo: 2 },
      { id: 203, workDate: addDaysMock(THIS_MONDAY, 2), period: '上午', content: '全中心信息化设备巡检与台账更新', person: '王五', sortNo: 3 }
    ]
  },
  {
    id: 12,
    weekStart: '2026-12-29',
    weekEnd: addDaysMock('2026-12-29', 6),
    items: [
      { id: 211, workDate: '2026-12-29', period: '上午', content: '中心区视频监控系统年终维护', person: '张三', sortNo: 1 },
      { id: 212, workDate: '2026-12-31', period: '下午', content: '通信线路巡检测试', person: '赵六', sortNo: 2 }
    ]
  }
]

function mkUnit(orgId, status) {
  const org = ORGS.find((o) => o.id === orgId)
  return { orgId, orgName: org ? org.name : String(orgId), status, statusText: STATUS_TEXT[status] }
}

/**
 * 增补 v2 第 31.1 节：mock 扮演后端，为**每个节点**下发 `nodeRedFlag`。
 * 规则与后端逐字一致：`未完成 && (节点日期 − 今天) <= 3 天`；负天数（已过期）同样算红；
 * 节点已完成 → 不红；通知整体已完成 → 全部节点不红。
 */
function mockNodeRedFlag(node, noticeComplete) {
  if (noticeComplete) return false
  if (node.done) return false
  const d = new Date(String(node.nodeTime).replace(' ', 'T'))
  if (isNaN(d.getTime())) return false
  const nodeDayMs = Date.UTC(d.getFullYear(), d.getMonth(), d.getDate())
  const now = new Date()
  const todayMs = Date.UTC(now.getFullYear(), now.getMonth(), now.getDate())
  return Math.round((nodeDayMs - todayMs) / 86400000) <= 3
}

function mkNotice(o) {
  return {
    id: ++nextNoticeId,
    title: o.title,
    content: o.content,
    category: o.category || '安全生产',
    note: o.note || '',
    workType: o.workType || 'SHORT',
    workTypeSub: o.workTypeSub || 'MULTI',
    workTypeChanged: !!o.workTypeChanged,
    nodes: (o.nodes || []).map((n) => ({
      id: ++nextNodeId,
      nodeTime: n.nodeTime,
      label: n.label || '',
      done: !!n.done,
      nodeRedFlag: mockNodeRedFlag({ nodeTime: n.nodeTime, done: !!n.done }, !!o.complete)
    })),
    activeNodeTime: null,
    nodeCount: (o.nodes || []).length,
    redFlag: !!o.redFlag,
    overdue: !!o.overdue,
    highlight: !!o.highlight,
    complete: !!o.complete,
    createdAt: o.createdAt || fmt(new Date()),
    // 增补 v2 第 24.1 节：通知日期（yyyy-MM-dd），缺省=录入当天
    noticeDate: o.noticeDate || PAD(new Date().getFullYear()) + '-' + PAD(new Date().getMonth() + 1) + '-' + PAD(new Date().getDate()),
    units: o.units || [2, 3, 4].map((id) => mkUnit(id, 'UNVIEWED'))
  }
}

const NOTICES = [
  // 增补 v2 第 31.1 节验收用：三个节点 —— +2 天（红）、-2 天已过期（红）、+5 天（不红）
  mkNotice({
    title: '[v31] 标红判定验证（+2 / -2 过期 / +5）',
    content: '本条仅供 31.1 标红规则验收：+2 天与已过期 -2 天必须标红，+5 天不得标红。',
    category: '其他',
    note: '验收数据，勿当真',
    workType: 'SHORT',
    workTypeSub: 'MULTI',
    nodes: [
      { nodeTime: fmt(shift(2, 18, 0)), label: '节点 +2 天（应红）' },
      { nodeTime: fmt(shift(-2, 9, 0)), label: '节点 -2 天已过期（应红）' },
      { nodeTime: fmt(shift(5, 9, 0)), label: '节点 +5 天（不应红）' }
    ],
    units: [mkUnit(2, 'UNVIEWED'), mkUnit(3, 'UNVIEWED'), mkUnit(4, 'UNVIEWED')]
  }),
  mkNotice({
    title: '关于开展冬季应急值班检查的通知',
    content:
      '各部门：\n为检验冬季应急值班落实情况，定于 11 月 20 日前上报值班表，11 月 25 日组织现场验收。\n请各单位高度重视，按时间节点报送材料，逾期视为未完成。\n内容较长段落用于验证「详细」模式截断与悬浮查看全文的效果。'.repeat(2),
    category: '安全生产',
    note: '值班室留存一份纸质版',
    workType: 'SHORT',
    workTypeSub: 'MULTI',
    nodes: [
      { nodeTime: fmt(shift(2, 18, 0)), label: '上报截止' },
      { nodeTime: fmt(shift(7, 9, 0)), label: '组织验收' }
    ],
    activeNodeTime: fmt(shift(2, 18, 0)),
    redFlag: true,
    // 演示「中心点提醒 → 首次加载置顶标黄 + 左侧橙色竖条」
    highlight: true,
    units: [mkUnit(2, 'VIEWED'), mkUnit(3, 'ACCEPTED'), mkUnit(4, 'UNVIEWED')]
  }),
  mkNotice({
    title: '宣传文化教育材料报送',
    content: '请各单位于本周五前将季度宣传文化教育材料报送中心办公室。',
    category: '宣传文化',
    note: '',
    workType: 'SHORT',
    workTypeSub: 'FAR_SINGLE',
    nodes: [{ nodeTime: fmt(shift(-3, 23, 59)), label: '报送截止' }],
    activeNodeTime: fmt(shift(-3, 23, 59)),
    redFlag: true,
    overdue: true,
    units: [mkUnit(2, 'DONE'), mkUnit(3, 'DONE'), mkUnit(4, 'VIEWED')]
  }),
  mkNotice({
    title: '物资保障物资清点',
    content: '各部门按季度清点物资保障物资，形成台账备查，12 月中旬前完成。',
    category: '物资保障',
    note: '台账模板见中心办公室共享目录',
    workType: 'LONG',
    workTypeSub: 'FAR_SINGLE',
    nodes: [{ nodeTime: fmt(shift(30, 23, 59)), label: '台账报送' }],
    activeNodeTime: fmt(shift(30, 23, 59)),
    units: [mkUnit(2, 'UNVIEWED'), mkUnit(3, 'UNVIEWED'), mkUnit(4, 'UNVIEWED')]
  }),
  mkNotice({
    title: '值班电话变更通知',
    content: '中心值班电话自即日起变更为 0000-000000，请各单位更新联系方式。',
    category: '其他',
    note: '已知悉即可，无需回复',
    workType: 'LONG',
    workTypeSub: 'NONE',
    nodes: [],
    activeNodeTime: null,
    workTypeChanged: true,
    units: [mkUnit(2, 'DONE'), mkUnit(3, 'DONE'), mkUnit(4, 'DONE')],
    complete: true
  })
]

function recalc(notice) {
  const nodes = [...notice.nodes].sort((a, b) => new Date(a.nodeTime) - new Date(b.nodeTime))
  // 先按最新 done/complete 重算每个节点的标红（等价于后端每次查询时的裁定）
  notice.nodes.forEach((n) => {
    n.nodeRedFlag = mockNodeRedFlag(n, !!notice.complete)
  })
  const active = nodes.find((n) => !n.done) || nodes[nodes.length - 1] || null
  notice.activeNodeTime = active ? active.nodeTime : null
  notice.nodeCount = nodes.length
  notice.workTypeSub = nodes.length >= 2 ? 'MULTI' : nodes.length === 1 ? 'FAR_SINGLE' : 'NONE'
  if (!active) {
    notice.workType = 'SHORT'
    notice.redFlag = false
    notice.overdue = false
    return
  }
  const days = Math.ceil((new Date(active.nodeTime).getTime() - Date.now()) / 86400000)
  notice.workType = days <= 7 ? 'SHORT' : 'LONG'
  // 增补 v2 第 31.1 节：通知整体 redFlag 的阈值与节点一致（longThresholdDays = 3）
  notice.redFlag = !notice.complete && days <= 3
  notice.overdue = days < 0
}

NOTICES.forEach(recalc)

function listItem(n, seq, full) {
  const doneCount = n.units.filter((u) => u.status === 'DONE').length
  const viewedCount = n.units.filter((u) => u.status !== 'UNVIEWED').length
  const item = {
    id: n.id,
    seq,
    title: n.title,
    note: n.note,
    category: n.category,
    workType: n.workType,
    workTypeSub: n.workTypeSub,
    workTypeChanged: n.workTypeChanged,
    // 增补 v2 第 31.1 节：列表里**每个节点**也必须带 nodeRedFlag（前端只读该字段）
    nodes: n.nodes.map((x) => ({
      id: x.id,
      nodeTime: x.nodeTime,
      label: x.label,
      done: x.done,
      nodeRedFlag: typeof x.nodeRedFlag === 'boolean' ? x.nodeRedFlag : mockNodeRedFlag(x, !!n.complete)
    })),
    activeNodeTime: n.activeNodeTime,
    nodeCount: n.nodeCount,
    redFlag: n.redFlag,
    overdue: n.overdue,
    highlight: n.highlight,
    complete: n.complete,
    createdAt: n.createdAt,
    noticeDate: n.noticeDate,
    unitSummary: `${viewedCount}/${n.units.length} 已查看 · ${doneCount}/${n.units.length} 已完成`,
    units: n.units.map((u) => ({ orgId: u.orgId, orgName: u.orgName, status: u.status, statusText: u.statusText }))
  }
  if (full) item.content = n.content
  return item
}

function currentUser() {
  const u = ROLE_BY_USERNAME[currentUsername] || ROLE_BY_USERNAME.admin
  return u
}
let currentUsername = 'admin'

function handle(method, path, query, body) {
  const m = path.replace(/^\/api/, '')
  let match

  if (m === '/auth/login' && method === 'post') {
    const username = body && body.username
    if (!ROLE_BY_USERNAME[username]) {
      return { status: 200, payload: { code: 1, message: '用户名或密码错误', data: null } }
    }
    currentUsername = username
    return { status: 200, payload: { code: 0, message: 'ok', data: { token: 'mock-token', user: currentUser() } } }
  }
  if (m === '/auth/me' && method === 'get') {
    return { status: 200, payload: { code: 0, message: 'ok', data: currentUser() } }
  }
  if (m === '/orgs' && method === 'get') {
    return { status: 200, payload: { code: 0, message: 'ok', data: ORGS } }
  }
  if (m === '/users' && method === 'get') {
    return { status: 200, payload: { code: 0, message: 'ok', data: USERS } }
  }
  if (m === '/users' && method === 'post') {
    const u = { id: ++nextNoticeId, enabled: true, ...body }
    USERS.push(u)
    return { status: 200, payload: { code: 0, message: 'ok', data: u } }
  }
  if ((match = m.match(/^\/users\/(\d+)$/))) {
    const id = +match[1]
    const idx = USERS.findIndex((u) => u.id === id)
    if (idx < 0) return { status: 200, payload: { code: 1, message: '账号不存在', data: null } }
    if (method === 'put') {
      USERS[idx] = { ...USERS[idx], ...body, id }
      return { status: 200, payload: { code: 0, message: 'ok', data: USERS[idx] } }
    }
    if (method === 'delete') {
      USERS.splice(idx, 1)
      return { status: 200, payload: { code: 0, message: 'ok', data: null } }
    }
  }
  // ——— 周工作安排（增补 v2 第 24.4 节，仅技术组账号） ———
  if (['/week-plans', '/week-plan-items'].some((p) => m === p || m.startsWith(p + '/'))) {
    // 增补 v2 第 25.1 节：中心与全部部门都能用（每个账号各自一份）；第 31.4 节访客也可用
    const u = currentUser()
    if (!['HQ', 'DEPT', 'GUEST'].includes(u.role)) {
      return { status: 200, payload: { code: 403, message: '该账号不能使用周工作安排', data: null } }
    }
    if (m === '/week-plans' && method === 'get') {
      const rows = WEEK_PLANS.slice()
        .sort((a, b) => (a.weekStart < b.weekStart ? 1 : -1))
        .map(mockWeekSummary)
      return { status: 200, payload: { code: 0, message: 'ok', data: rows } }
    }
    // 导出 .xlsx（mock 只回一小段文本，用于验证 blob 下载与文件名解析链路）
    if ((match = m.match(/^\/week-plans\/(\d+)\/export$/)) && method === 'get') {
      const plan = WEEK_PLANS.find((p) => p.id === +match[1])
      if (!plan) return { status: 200, payload: { code: 404, message: '该周不存在', data: null } }
      const name = `${mockWeekTitle(plan.weekStart)}${u.orgName || ''}周工作安排.xlsx`
      return {
        status: 200,
        payload: new Blob([`[mock] ${name}`], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }),
        headers: {
          'content-type': 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
          'content-disposition': `attachment; filename="week-plan.xlsx"; filename*=UTF-8''${encodeURIComponent(name)}`
        }
      }
    }
    if (m === '/week-plans' && method === 'post') {
      const ws = (body && body.weekStart) || ''
      if (!/^\d{4}-\d{2}-\d{2}$/.test(ws)) {
        return { status: 200, payload: { code: 400, message: 'weekStart 格式应为 yyyy-MM-dd', data: null } }
      }
      if (WEEK_PLANS.some((p) => p.weekStart === ws)) {
        return { status: 200, payload: { code: 400, message: '该周已存在', data: null } }
      }
      const plan = { id: ++nextPlanId, weekStart: ws, weekEnd: addDaysMock(ws, 6), items: [] }
      WEEK_PLANS.push(plan)
      return { status: 200, payload: { code: 0, message: 'ok', data: { id: plan.id } } }
    }
    if ((match = m.match(/^\/week-plans\/(\d+)$/))) {
      const plan = WEEK_PLANS.find((p) => p.id === +match[1])
      if (!plan) return { status: 200, payload: { code: 404, message: '该周不存在', data: null } }
      if (method === 'get') {
        return {
          status: 200,
          payload: {
            code: 0,
            message: 'ok',
            data: {
              ...mockWeekSummary(plan),
              items: plan.items.slice().sort(byItemOrder).map((it) => ({ ...it }))
            }
          }
        }
      }
      if (method === 'delete') {
        WEEK_PLANS.splice(WEEK_PLANS.indexOf(plan), 1)
        return { status: 200, payload: { code: 0, message: 'ok', data: null } }
      }
    }
    if ((match = m.match(/^\/week-plans\/(\d+)\/items$/)) && method === 'post') {
      const plan = WEEK_PLANS.find((p) => p.id === +match[1])
      if (!plan) return { status: 200, payload: { code: 404, message: '该周不存在', data: null } }
      const sortNo = plan.items.reduce((mx, it) => Math.max(mx, it.sortNo || 0), 0) + 1
      const item = {
        id: ++nextItemId,
        workDate: (body && body.workDate) || plan.weekStart,
        period: (body && body.period) || '上午',
        content: (body && body.content) || '',
        person: (body && body.person) || '',
        sortNo
      }
      plan.items.push(item)
      return { status: 200, payload: { code: 0, message: 'ok', data: { ...item } } }
    }
    if ((match = m.match(/^\/week-plan-items\/(\d+)$/))) {
      const itemId = +match[1]
      let hit = null
      let owner = null
      WEEK_PLANS.forEach((p) => {
        const it = p.items.find((x) => x.id === itemId)
        if (it) {
          hit = it
          owner = p
        }
      })
      if (!hit) return { status: 200, payload: { code: 404, message: '该行不存在', data: null } }
      if (method === 'put') {
        hit.workDate = (body && body.workDate) || hit.workDate
        hit.period = (body && body.period) || hit.period
        hit.content = body && body.content != null ? body.content : hit.content
        hit.person = body && body.person != null ? body.person : hit.person
        return { status: 200, payload: { code: 0, message: 'ok', data: { ...hit } } }
      }
      if (method === 'delete') {
        owner.items = owner.items.filter((x) => x.id !== itemId)
        return { status: 200, payload: { code: 0, message: 'ok', data: null } }
      }
    }
  }

  if (m === '/notices/ai-parse' && method === 'post') {
    const content = (body && body.content) || ''
    const nodes = []
    const re = /(\d{1,2})[.\-/月](\d{1,2})/g
    let mm
    while ((mm = re.exec(content)) && nodes.length < 5) {
      const y = new Date().getFullYear()
      nodes.push({
        date: `${y}-${PAD(+mm[1])}-${PAD(+mm[2])}`,
        time: '23:59',
        label: nodes.length === 0 ? '上报截止' : '组织验收'
      })
    }
    return {
      status: 200,
      payload: {
        code: 0,
        message: 'ok',
        data: {
          title: (content.split(/[。\n！？]/)[0] || '未命名通知').slice(0, 20),
          category: /宣传文化/.test(content) ? '宣传文化' : /物资保障|物资/.test(content) ? '物资保障' : '安全生产',
          nodes,
          // 增补 v2 第 24.3 节：联系人 / 联系方式（AI 抽不到时后端会正则兜底）
          contact: (content.match(/联系人[:：]?\s*([\u4e00-\u9fa5]{2,5})/) || [])[1] || null,
          phone: (content.match(/1[3-9]\d{9}/) || [])[0] || null,
          source: 'fallback',
          raw: '[mock] 本地规则兜底'
        }
      }
    }
  }
  if (m === '/notices' && method === 'get') {
    const tab = query.tab || 'all'
    const workTypes = query.workTypes ? String(query.workTypes).split(',').filter(Boolean) : []
    const view = query.view || 'simple'
    const sort = query.sort || 'createdAt'
    const order = query.order || 'desc'
    const keyword = query.keyword || ''
    const page = +(query.page || 1)
    const size = +(query.size || 50)
    let rows = NOTICES.filter((n) => {
      if (tab === 'done') return n.complete
      if (n.complete) return false
      if (tab === 'today') return n.createdAt.slice(0, 10) === fmt(new Date()).slice(0, 10)
      if (tab === 'earlier') return n.createdAt.slice(0, 10) < fmt(new Date()).slice(0, 10)
      return true
    })
    if (workTypes.length) rows = rows.filter((n) => workTypes.includes(n.workType))
    if (keyword) rows = rows.filter((n) => (n.title + n.content + n.note).includes(keyword))
    rows.sort((a, b) => {
      if (sort === 'nodeTime') {
        const av = a.activeNodeTime ? new Date(a.activeNodeTime).getTime() : Number.MAX_SAFE_INTEGER
        const bv = b.activeNodeTime ? new Date(b.activeNodeTime).getTime() : Number.MAX_SAFE_INTEGER
        return order === 'asc' ? av - bv : bv - av
      }
      const av = new Date(a.createdAt).getTime()
      const bv = new Date(b.createdAt).getTime()
      return order === 'asc' ? av - bv : bv - av
    })
    // 增补 v2 第 25.4 节：当前账号置顶的排最前（其余保持原排序）
    rows.sort((a, b) => (PINS.has(pinKey(b.id)) ? 1 : 0) - (PINS.has(pinKey(a.id)) ? 1 : 0))
    const total = rows.length
    const start = (page - 1) * size
    const items = rows.slice(start, start + size).map((n, i) => {
      const it = listItem(n, start + i + 1, view === 'full')
      it.pinned = PINS.has(pinKey(n.id))
      return it
    })
    return { status: 200, payload: { code: 0, message: 'ok', data: { total, items } } }
  }
  if (m === '/notices' && method === 'post') {
    const n = mkNotice({
      title: body.title,
      content: body.content,
      category: body.category,
      note: body.note,
      noticeDate: body.noticeDate,
      nodes: body.nodes || [],
      units: (body.recipientOrgIds || [2, 3, 4]).map((id) => mkUnit(id, 'UNVIEWED'))
    })
    recalc(n)
    NOTICES.unshift(n)
    return { status: 200, payload: { code: 0, message: 'ok', data: { id: n.id } } }
  }
  if (m === '/notices/reminders/due' && method === 'get') {
    const out = []
    REMINDERS.forEach((remindAt, key) => {
      if (!key.startsWith(`${currentUser().id}:`)) return
      if (FIRED.has(key)) return
      const noticeId = +key.split(':')[1]
      if (remindAt <= fmt(new Date()).slice(0, 16)) {
        const n = NOTICES.find((x) => x.id === noticeId)
        out.push({ noticeId, title: n ? n.title : null, remindAt, fired: true })
        FIRED.add(key)
      }
    })
    return { status: 200, payload: { code: 0, message: 'ok', data: out } }
  }
  if (m === '/notices/purge' && method === 'post') {
    return { status: 200, payload: { code: 0, message: 'ok', data: { deleted: 0, beforeDate: body && body.beforeDate } } }
  }
  if ((match = m.match(/^\/notices\/(\d+)(\/.*)?$/))) {
    const id = +match[1]
    const tail = match[2] || ''
    const n = NOTICES.find((x) => x.id === id)
    if (!n) return { status: 200, payload: { code: 1, message: '通知不存在', data: null } }
    if (method === 'get' && !tail) {
      const item = listItem(n, 1, true)
      item.units = n.units.map((u) => ({ ...u }))
      item.canEdit = ['ADMIN', 'HQ'].includes(currentUser().role)
      item.canRemind = ['ADMIN', 'HQ'].includes(currentUser().role)
      item.canComplete = ['ADMIN', 'HQ'].includes(currentUser().role)
      // 增补 v2 第 25.2 / 25.4 / 25.5 节
      item.remarks = remarkViews(id)
      item.pinned = PINS.has(pinKey(id))
      item.remindAt = REMINDERS.get(reminderKey(id)) || null
      item.scope = n.scope || 'SHARED'
      return { status: 200, payload: { code: 0, message: 'ok', data: item } }
    }
    // ——— 增补 v2 第 25.2 / 25.4 / 25.5 节：备注、置顶、提醒（按账号） ———
    if (tail === '/remark' && method === 'put') {
      const content = String((body && body.content) || '')
      const map = REMARKS.get(id) || {}
      if (content.trim()) map[currentUser().id] = content
      else delete map[currentUser().id]
      REMARKS.set(id, map)
      return { status: 200, payload: { code: 0, message: 'ok', data: { remarks: remarkViews(id) } } }
    }
    if (tail === '/pin' && (method === 'post' || method === 'delete')) {
      if (method === 'post') PINS.add(pinKey(id))
      else PINS.delete(pinKey(id))
      return { status: 200, payload: { code: 0, message: 'ok', data: { pinned: method === 'post' } } }
    }
    if (tail === '/reminder' && method === 'put') {
      const remindAt = (body && body.remindAt) || ''
      if (!remindAt) return { status: 200, payload: { code: 400, message: 'remindAt 不能为空', data: null } }
      REMINDERS.set(reminderKey(id), remindAt)
      return { status: 200, payload: { code: 0, message: 'ok', data: { remindAt } } }
    }
    if (tail === '/reminder' && method === 'delete') {
      REMINDERS.delete(reminderKey(id))
      return { status: 200, payload: { code: 0, message: 'ok', data: { remindAt: null } } }
    }

    if (method === 'put' && !tail) {
      n.title = body.title
      n.content = body.content
      n.category = body.category
      n.note = body.note
      if (body.noticeDate) n.noticeDate = body.noticeDate
      n.nodes = (body.nodes || []).map((x) => ({ id: ++nextNodeId, nodeTime: x.nodeTime, label: x.label || '', done: false }))
      n.units = (body.recipientOrgIds || []).map((oid) => mkUnit(oid, 'UNVIEWED'))
      recalc(n)
      return { status: 200, payload: { code: 0, message: 'ok', data: null } }
    }
    if (method === 'delete' && !tail) {
      const i = NOTICES.findIndex((x) => x.id === id)
      NOTICES.splice(i, 1)
      return { status: 200, payload: { code: 0, message: 'ok', data: null } }
    }
    if (tail === '/complete') {
      n.complete = true
      n.nodes.forEach((x) => (x.done = true))
      n.units.forEach((u) => (u.status = 'DONE'))
      n.highlight = false
      recalc(n)
      return { status: 200, payload: { code: 0, message: 'ok', data: null } }
    }
    if (tail === '/uncomplete') {
      n.complete = false
      n.units.forEach((u) => (u.status = 'ACCEPTED'))
      recalc(n)
      return { status: 200, payload: { code: 0, message: 'ok', data: null } }
    }
    if (tail === '/accept' || tail === '/unit-complete' || tail === '/unit-uncomplete') {
      const me = currentUser()
      const u = n.units.find((x) => x.orgId === me.orgId)
      if (u) {
        if (tail === '/accept') u.status = 'ACCEPTED'
        if (tail === '/unit-complete') u.status = 'DONE'
        if (tail === '/unit-uncomplete') u.status = 'ACCEPTED'
        u.statusText = STATUS_TEXT[u.status]
      }
      return { status: 200, payload: { code: 0, message: 'ok', data: null } }
    }
    if (tail === '/remind') {
      n.highlight = true
      return { status: 200, payload: { code: 0, message: 'ok', data: null } }
    }
    if (tail === '/ack-type-change') {
      n.workTypeChanged = false
      return { status: 200, payload: { code: 0, message: 'ok', data: null } }
    }
    if ((match = tail.match(/^\/nodes\/(\d+)\/(done|undo)$/))) {
      const node = n.nodes.find((x) => x.id === +match[1])
      if (node) node.done = match[2] === 'done'
      recalc(n)
      return { status: 200, payload: { code: 0, message: 'ok', data: null } }
    }
  }
  if (m === '/ai-config' && method === 'get') {
    return {
      status: 200,
      payload: {
        code: 0,
        message: 'ok',
        data: { id: 1, baseUrl: 'http://127.0.0.1:11434', model: '', apiMode: 'openai', timeoutSec: 60, enabled: false }
      }
    }
  }
  if (m === '/ai-config' && method === 'put') {
    return { status: 200, payload: { code: 0, message: 'ok', data: body } }
  }
  if (m === '/ai-config/test' && method === 'post') {
    return {
      status: 200,
      payload: { code: 0, message: 'ok', data: { ok: true, elapsedMs: 412, model: 'mock-model', message: '[mock] 连通性测试假数据' } }
    }
  }
  if (m === '/backups' && method === 'get') {
    return {
      status: 200,
      payload: {
        code: 0,
        message: 'ok',
        data: [
          {
            id: 2,
            backupType: 'ROLLING',
            filePath: 'backups/rolling.sql.gz',
            sizeBytes: 1543221,
            startedAt: fmt(new Date(Date.now() - 60000)),
            finishedAt: fmt(new Date()),
            status: 'OK',
            message: '[mock]'
          },
          {
            id: 1,
            backupType: 'YEARLY',
            filePath: 'backups/yearly/2026.sql.gz',
            sizeBytes: 2048000,
            startedAt: fmt(new Date(Date.now() - 86400000)),
            finishedAt: fmt(new Date(Date.now() - 86390000)),
            status: 'OK',
            message: '[mock]'
          }
        ]
      }
    }
  }
  if ((m === '/backups/run' || m === '/backups/yearly') && method === 'post') {
    return { status: 200, payload: { code: 0, message: 'ok', data: { success: true } } }
  }
  // ——— 增补 v2 第 25.3 节：公共勤务统计（共享表，改/删仅限本人行） ———
  if (m === '/duty-stats' || m.startsWith('/duty-stats/')) {
    const u = currentUser()
    const view = (r) => ({ ...r, mine: Number(r.ownerUserId) === Number(u.id) })
    if (m === '/duty-stats' && method === 'get') {
      let rows = DUTY_STATS.slice()
      const kw = (query.keyword || '').trim()
      if (kw) rows = rows.filter((r) => [r.unit, r.dutyType, r.person, r.timeText, r.note].join(' ').includes(kw))
      if (query.unit) rows = rows.filter((r) => r.unit === query.unit)
      if (query.dutyType) rows = rows.filter((r) => r.dutyType === query.dutyType)
      const field = ['unit', 'dutyType', 'timeText'].includes(query.sort) ? query.sort : 'id'
      const dir = query.order === 'asc' ? 1 : -1
      rows.sort((a, b) => (String(a[field]) < String(b[field]) ? -1 : 1) * dir)
      return { status: 200, payload: { code: 0, message: 'ok', data: rows.map(view) } }
    }
    if (m === '/duty-stats' && method === 'post') {
      const row = {
        id: ++nextDutyId,
        ownerUserId: u.id,
        ownerName: u.displayName,
        unit: body.unit || '',
        dutyType: body.dutyType || '',
        person: body.person || '',
        timeText: body.timeText || '',
        note: body.note || ''
      }
      DUTY_STATS.push(row)
      return { status: 200, payload: { code: 0, message: 'ok', data: view(row) } }
    }
    if ((match = m.match(/^\/duty-stats\/(\d+)$/))) {
      const row = DUTY_STATS.find((r) => r.id === +match[1])
      if (!row) return { status: 200, payload: { code: 404, message: '该行不存在', data: null } }
      if (Number(row.ownerUserId) !== Number(u.id)) {
        return { status: 200, payload: { code: 403, message: '只能修改或删除自己的行', data: null } }
      }
      if (method === 'put') {
        ;['unit', 'dutyType', 'person', 'timeText', 'note'].forEach((k) => {
          if (body && body[k] != null) row[k] = body[k]
        })
        return { status: 200, payload: { code: 0, message: 'ok', data: view(row) } }
      }
      if (method === 'delete') {
        DUTY_STATS.splice(DUTY_STATS.indexOf(row), 1)
        return { status: 200, payload: { code: 0, message: 'ok', data: null } }
      }
    }
  }

  // ——— 增补 v2 第 26 节：参会任务统计表（技术组专属） ———
  if (m === '/attend' || m.startsWith('/attend/')) {
    const u = currentUser()
    const isTech = u.role === 'DEPT' && String(u.orgName || '').includes('技术组')
    if (!isTech) {
      return { status: 200, payload: { code: 403, message: '仅技术组账号可用参会任务统计表', data: null } }
    }
    if (m === '/attend/persons' && method === 'get') {
      const rows = ATTEND_PERSONS.filter((p) => !p.deleted)
        .sort((a, b) => (a.sortNo || 0) - (b.sortNo || 0))
        .map((p) => ({ id: p.id, name: p.name, sortNo: p.sortNo }))
      return { status: 200, payload: { code: 0, message: 'ok', data: rows } }
    }
    if (m === '/attend/persons' && method === 'post') {
      const name = String((body && body.name) || '').trim()
      if (!name) return { status: 200, payload: { code: 400, message: '姓名不能为空', data: null } }
      if (ATTEND_PERSONS.some((p) => !p.deleted && p.name === name)) {
        return { status: 200, payload: { code: 409, message: '名单里已有同名人员', data: null } }
      }
      const person = { id: ++nextAttendPersonId, name, sortNo: ATTEND_PERSONS.length + 1, deleted: 0 }
      ATTEND_PERSONS.push(person)
      return { status: 200, payload: { code: 0, message: 'ok', data: { id: person.id, name: person.name } } }
    }
    if ((match = m.match(/^\/attend\/persons\/(\d+)$/)) && method === 'delete') {
      const person = ATTEND_PERSONS.find((p) => p.id === +match[1])
      if (!person) return { status: 200, payload: { code: 404, message: '该人员不存在', data: null } }
      person.deleted = 1
      return { status: 200, payload: { code: 0, message: 'ok', data: null } }
    }
    if (m === '/attend/records' && method === 'get') {
      return { status: 200, payload: { code: 0, message: 'ok', data: attendView(query) } }
    }
    if (m === '/attend/records' && method === 'post') {
      return mockAttendSave(body, null)
    }
    if ((match = m.match(/^\/attend\/records\/(\d+)$/))) {
      const id = +match[1]
      if (method === 'put') return mockAttendSave(body, id)
      if (method === 'delete') {
        const idx = ATTEND_RECORDS.findIndex((r) => r.id === id)
        if (idx < 0) return { status: 200, payload: { code: 404, message: '该记录不存在', data: null } }
        ATTEND_RECORDS.splice(idx, 1)
        return { status: 200, payload: { code: 0, message: 'ok', data: null } }
      }
    }
    if (m === '/attend/export' && method === 'get') {
      const v = attendView(query)
      const name = attendExportName(v)
      const text = `[mock] ${name}\n姓名 | ${v.dates.join(' | ')}`
      return {
        status: 200,
        payload: new Blob([text], {
          type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'
        }),
        headers: {
          'content-type': 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
          'content-disposition': `attachment; filename="attend.xlsx"; filename*=UTF-8''${encodeURIComponent(name)}`
        }
      }
    }
  }

  // ——— 经常性工作（增补 v2 §32.3 / §48 / §49：完成本周期 → 下一周期；停用；完成历史） ———
  if (m === '/routine-tasks' || m.startsWith('/routine-tasks/')) {
    const doneMatch = m.match(/^\/routine-tasks\/(\d+)\/done$/)
    const disableMatch = m.match(/^\/routine-tasks\/(\d+)\/disable$/)
    const enableMatch = m.match(/^\/routine-tasks\/(\d+)\/enable$/)
    const logsMatch = m.match(/^\/routine-tasks\/(\d+)\/logs$/)
    const idMatch = m.match(/^\/routine-tasks\/(\d+)$/)
    if (m === '/routine-tasks' && method === 'get') {
      const tab = query.tab || 'all'
      const enabledMode = query.enabled == null || query.enabled === '' ? '1' : String(query.enabled)
      const visible = ROUTINE_TASKS.filter((t) =>
        enabledMode === 'all' ? true : enabledMode === '0' ? !isRoutineEnabled(t) : isRoutineEnabled(t)
      )
      const views = visible.map(routineView)
      const rows = views.filter((v) =>
        tab === 'done' ? v.doneThisCycle || v.done : tab === 'due' ? v.notify : true
      )
      return {
        status: 200,
        payload: {
          code: 0,
          message: 'ok',
          data: {
            tab,
            enabled: enabledMode,
            total: rows.length,
            items: rows,
            page: 1,
            size: 50,
            dueCount: views.filter((v) => v.notify).length,
            doneCount: views.filter((v) => v.doneThisCycle || v.done).length,
            allCount: views.length
          }
        }
      }
    }
    if (m === '/routine-tasks' && method === 'post') {
      ;((globalThis.__ROUTINE_SUBMITS__ ||= []).push({ method: 'POST', body }))
      const t = routineSave(body)
      ROUTINE_TASKS.push(t)
      return { status: 200, payload: { code: 0, message: 'ok', data: routineView(t) } }
    }
    // §49.2：完成本周期 —— 写 lastDoneAt/nextFrom、done 保持 0、追加一条完成记录
    if (doneMatch && method === 'post') {
      const t = ROUTINE_TASKS.find((x) => x.id === +doneMatch[1])
      if (!t) return { status: 200, payload: { code: 404, message: '该条不存在', data: null } }
      if (!isRoutineEnabled(t)) {
        return { status: 200, payload: { code: 409, message: '该经常性工作已停用，无法标记完成', data: null } }
      }
      const cycleDate = routineResolve(t).date
      const now = nowStr()
      t.lastDoneAt = now
      t.doneAt = now
      t.nextFrom = addDaysStr(cycleDate, 1)
      t.done = false
      ROUTINE_LOGS.unshift({
        id: ++routineLogId,
        taskId: t.id,
        dueDate: cycleDate,
        doneAt: now,
        doneBy: currentUsername,
        title: t.title
      })
      return { status: 200, payload: { code: 0, message: 'ok', data: routineView(t) } }
    }
    // §49.4：停用 / 启用
    if ((disableMatch || enableMatch) && method === 'post') {
      const id = +(disableMatch ? disableMatch[1] : enableMatch[1])
      const t = ROUTINE_TASKS.find((x) => x.id === id)
      if (!t) return { status: 200, payload: { code: 404, message: '该条不存在', data: null } }
      t.enabled = !!enableMatch
      return { status: 200, payload: { code: 0, message: 'ok', data: routineView(t) } }
    }
    // §49.3：最近完成记录（默认 5 条，doneAt 倒序）
    if (logsMatch && method === 'get') {
      const id = +logsMatch[1]
      const t = ROUTINE_TASKS.find((x) => x.id === id)
      if (!t) return { status: 200, payload: { code: 404, message: '该条不存在', data: null } }
      const n = Math.min(50, Math.max(1, +(query.limit || 5)))
      const items = ROUTINE_LOGS.filter((r) => r.taskId === id).slice(0, n)
      return {
        status: 200,
        payload: {
          code: 0,
          message: 'ok',
          data: { taskId: id, title: t.title, limit: n, total: items.length, items }
        }
      }
    }
    if (idMatch) {
      const idx = ROUTINE_TASKS.findIndex((x) => x.id === +idMatch[1])
      if (idx < 0) return { status: 200, payload: { code: 404, message: '该条不存在', data: null } }
      if (method === 'put') {
        ;((globalThis.__ROUTINE_SUBMITS__ ||= []).push({ method: 'PUT', id: +idMatch[1], body }))
        ROUTINE_TASKS[idx] = { ...ROUTINE_TASKS[idx], ...routineSave(body, ROUTINE_TASKS[idx]) }
        return { status: 200, payload: { code: 0, message: 'ok', data: routineView(ROUTINE_TASKS[idx]) } }
      }
      if (method === 'delete') {
        ROUTINE_TASKS.splice(idx, 1)
        return { status: 200, payload: { code: 0, message: 'ok', data: null } }
      }
    }
  }

  return { status: 404, payload: { code: 404, message: `[mock] 未实现的接口：${method.toUpperCase()} ${m}`, data: null } }
}

/** 备注视图（按更新顺序；mock 用插入顺序） */
function remarkViews(noticeId) {
  const map = REMARKS.get(noticeId) || {}
  return Object.keys(map).map((uid) => {
    const u = USERS.find((x) => x.id === +uid) || {}
    const role = ROLE_BY_USERNAME[u.username] || {}
    return {
      userId: +uid,
      orgName: role.orgName || u.orgName || '未知单位',
      displayName: role.displayName || u.displayName || '',
      content: map[uid]
    }
  })
}

/** 提前提示量（天）：契约 §32.3 / §48.3 */
const ROUTINE_AHEAD_DAYS = { DAILY: 0, WEEKLY: 1, MONTHLY: 3, QUARTERLY: 7, HALFYEARLY: 7, YEARLY: 7 }

function todayStr() {
  const d = new Date()
  return `${d.getFullYear()}-${PAD(d.getMonth() + 1)}-${PAD(d.getDate())}`
}

/** 'yyyy-MM-dd HH:mm:ss'（契约 §49.2 的 lastDoneAt / 完成记录 doneAt 口径） */
function nowStr() {
  const d = new Date()
  return `${todayStr()} ${PAD(d.getHours())}:${PAD(d.getMinutes())}:${PAD(d.getSeconds())}`
}

function toDate(str) {
  const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(String(str || ''))
  return m ? new Date(+m[1], +m[2] - 1, +m[3]) : new Date()
}

/** 'yyyy-MM-dd' + n 天 */
function addDaysStr(str, n) {
  const d = toDate(str)
  d.setDate(d.getDate() + n)
  return `${d.getFullYear()}-${PAD(d.getMonth() + 1)}-${PAD(d.getDate())}`
}

let nextRoutineId = 1
let routineLogId = 0
const ROUTINE_TASKS = []
/** 完成记录（§49.3）：{id,taskId,dueDate,doneAt,doneBy,title}，新的在前 */
const ROUTINE_LOGS = []

function seedRoutine(o) {
  const t = {
    id: nextRoutineId++,
    orgId: 1,
    orgName: '中心',
    done: false,
    doneAt: null,
    content: '',
    enabled: true,
    lastDoneAt: null,
    nextFrom: null,
    ...o
  }
  ROUTINE_TASKS.push(t)
  return t
}

function isRoutineEnabled(t) {
  return !(t && t.enabled === false)
}

// 旧口径样本（无 dueRule）：改造前录入的数据继续按「无规则」解析路径显示与滚动
seedRoutine({ title: '每日交接班（旧数据·无规则）', cycle: 'DAILY', period: 'AM', dueDate: todayStr(), dueTime: '08:00' })
seedRoutine({ title: '每周一报送值班表', cycle: 'WEEKLY', dueRule: 'W1', dueTime: '09:00' })
seedRoutine({ title: '每月底上报应急值班计划', cycle: 'MONTHLY', dueRule: 'M_END', dueTime: '17:00' })
seedRoutine({ title: '每季度末整理装备台账', cycle: 'QUARTERLY', dueRule: 'Q_END', dueTime: '16:00' })
seedRoutine({ title: '每年年初制定年度值班方案', cycle: 'YEARLY', dueRule: 'Y_START', dueTime: '09:00' })
// 每日、今天到点 → 默认就是「提示中」行（黄底 + 置顶），用于验证「完成本期」
seedRoutine({ title: '每日晚饭后清点装备', cycle: 'DAILY', period: 'EVENING', dueDate: todayStr(), dueTime: '00:10' })
// 已停用样本（§49.4）：默认列表不显示，勾「显示已停用」才出现
seedRoutine({ title: '已停用的旧制度：每周五检查值班日志', cycle: 'WEEKLY', dueRule: 'W5', dueTime: '15:00', enabled: false })

/**
 * 契约 §49.2 的 mock 侧解析：anchor = max(today, next_from)；
 * 有规则 → 从 anchor 起第一个满足规则的日期；DAILY 按天滚动；其余无规则退回 due_date。
 * 解析结果 == today 且 lastDoneAt 也是 today → 顺延一个周期（完成后当天不再提示）。
 */
function routineResolve(t) {
  const cycle = String(t.cycle || 'DAILY').toUpperCase()
  const rule = t.dueRule ? String(t.dueRule).toUpperCase() : ''
  const today = todayStr()
  const anchor = !t.nextFrom || t.nextFrom < today ? today : t.nextFrom
  let date = null
  if (rule) date = formatDate(resolveNextDate(rule, toDate(anchor)))
  else if (cycle === 'DAILY') date = anchor
  else date = t.dueDate || null
  const lastDone = t.lastDoneAt ? String(t.lastDoneAt).slice(0, 10) : null
  if (date === today && lastDone === today) {
    date = rule ? formatDate(resolveNextDate(rule, toDate(addDaysStr(today, 1)))) : addDaysStr(today, 1)
  }
  if (!date) return { date: null, notifyAt: null }
  const tm = t.dueTime ? /^(\d{2}):(\d{2})/.exec(t.dueTime) : null
  const fallback = { AM: '09:00', PM: '15:00', EVENING: '20:00' }[t.period || 'AM'] || '09:00'
  const time = tm ? `${tm[1]}:${tm[2]}` : fallback
  const dt = new Date(toDate(date))
  dt.setHours(+time.slice(0, 2), +time.slice(3, 5), 0, 0)
  dt.setDate(dt.getDate() - (ROUTINE_AHEAD_DAYS[cycle] ?? 0))
  const notifyAt = `${dt.getFullYear()}-${PAD(dt.getMonth() + 1)}-${PAD(dt.getDate())} ${PAD(dt.getHours())}:${PAD(dt.getMinutes())}:00`
  return { date, time, notifyAt }
}

const ROUTINE_LEAD = { DAILY: 0, WEEKLY: 1, MONTHLY: 3, QUARTERLY: 7, HALFYEARLY: 7, YEARLY: 7 }

/** 契约 §49.2/§49.3 的列表视图（字段名与后端 RoutineTaskService.view 对齐） */
function routineView(t) {
  const cycle = String(t.cycle || 'DAILY').toUpperCase()
  const rule = t.dueRule ? String(t.dueRule).toUpperCase() : ''
  const r = routineResolve(t)
  const enabled = isRoutineEnabled(t)
  const nowText = nowStr()
  const notify = enabled && r.notifyAt != null && nowText >= r.notifyAt
  const lastDoneAt = t.lastDoneAt || null
  const doneThisCycle = !!lastDoneAt && !notify
  return {
    id: t.id,
    orgId: t.orgId,
    orgName: t.orgName,
    title: t.title,
    content: t.content,
    cycle,
    period: t.period || null,
    dueDate: r.date,
    dueTime: r.time || t.dueTime || null,
    dueRule: rule || null,
    dueRuleText: rule ? ruleTextOf(rule) : null,
    dueDateResolved: r.date,
    notifyAt: r.notifyAt,
    leadDays: ROUTINE_LEAD[cycle] ?? 0,
    notify,
    done: !!t.done,
    doneAt: t.doneAt || null,
    lastDoneAt,
    nextFrom: t.nextFrom || null,
    enabled,
    doneThisCycle
  }
}


function routineSave(body, base) {
  const b = body || {}
  const cycle = String(b.cycle || 'DAILY').toUpperCase()
  const out = {
    ...(base || {}),
    cycle,
    title: b.title || '',
    content: b.content || '',
    orgId: b.orgId || 1,
    orgName: '中心',
    period: cycle === 'DAILY' ? b.period || 'AM' : null,
    dueRule: cycle === 'DAILY' ? null : String(b.dueRule || '').toUpperCase() || null,
    dueDate: cycle === 'DAILY' ? b.dueDate || null : null,
    dueTime: b.dueTime || null
  }
  if (!base) {
    out.done = false
    out.doneAt = null
    out.enabled = true
    out.lastDoneAt = null
    out.nextFrom = null
    out.id = nextRoutineId++
  }
  return out
}

function parseQuery(url) {
  const q = {}
  const i = url.indexOf('?')
  if (i < 0) return q
  new URLSearchParams(url.slice(i + 1)).forEach((v, k) => {
    q[k] = v
  })
  return q
}

export function attachMockAdapter(instance) {
  instance.defaults.adapter = async (config) => {
    const method = (config.method || 'get').toLowerCase()
    const url = config.url || ''
    let body = config.data
    if (typeof body === 'string') {
      try {
        body = JSON.parse(body)
      } catch (e) {
        body = null
      }
    }
    // axios 把 GET 参数放在 config.params（不在 url 里），这里合并两者
    const query = { ...parseQuery(url), ...(config.params || {}) }
    Object.keys(query).forEach((k) => {
      const v = query[k]
      if (v === undefined || v === null) delete query[k]
      else if (Array.isArray(v)) query[k] = v.join(',')
    })
    const { status, payload, headers } = handle(method, url.split('?')[0], query, body)
    await new Promise((r) => setTimeout(r, 120))
    return { data: payload, status, statusText: 'OK', headers: headers || {}, config }
  }
}
