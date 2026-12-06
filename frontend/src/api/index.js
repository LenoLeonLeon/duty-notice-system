import http from './http.js'

// ——— 认证 ———
export const authApi = {
  login: (username, password) => http.post('/auth/login', { username, password }),
  me: () => http.get('/auth/me')
}

/**
 * 列表筛选参数 → axios query（空值/空数组一律不发）。
 * 列表与「跨页全选」的 ids 接口共用同一个函数，保证两边筛选口径完全一致。
 */
function compactQuery(params) {
  const query = {}
  Object.entries(params || {}).forEach(([k, v]) => {
    if (v === null || v === undefined || v === '') return
    if (Array.isArray(v)) {
      if (v.length) query[k] = v.join(',')
    } else {
      query[k] = v
    }
  })
  return query
}

// ——— 通知 ———
export const noticeApi = {
  /** POST /api/notices/ai-parse {content} */
  /**
   * POST /api/notices/ai-parse
   * 必须带 title 与 noticeDate：
   *   - title 用于让后端剥掉标题行（标题里的「2026年度…」不能被当成时间节点）
   *   - noticeDate 是相对时间的基准日（补录前期通知时「明天」要按补录日算，不是今天）
   */
  aiParse: (content, title, noticeDate) =>
    http.post('/notices/ai-parse', { content, title, noticeDate }),

  /**
   * POST /api/notices
   * {title,content,category,note,nodes:[{nodeTime,label}],recipientOrgIds:[2,3,4]}
   */
  create: (payload) => http.post('/notices', payload),

  /**
   * GET /api/notices?tab=all|today|earlier|done&workTypes=LONG,SHORT&view=simple|full
   *                &sort=createdAt|nodeTime&order=asc|desc&keyword=&page=1&size=50
   */
  list: (params) => http.get('/notices', { params: compactQuery(params) }),

  /**
   * 跨页全选用的 id 列表
   * GET /api/notices/ids?<与列表相同的筛选参数> → {code:0,data:[id...]}
   */
  ids: (params) => http.get('/notices/ids', { params: compactQuery(params) }),

  /** GET /api/notices/{id} */
  detail: (id) => http.get(`/notices/${id}`),

  /**
   * 通知态势（仅 GUEST，纯读、无副作用）
   * GET /api/notices/dashboard → {scope,totals,byStatus,byCategory,byUnit,byWorkType,urgent}
   */
  dashboard: () => http.get('/notices/dashboard'),

  /** PUT /api/notices/{id} 同样体 */
  update: (id, payload) => http.put(`/notices/${id}`, payload),

  remove: (id) => http.delete(`/notices/${id}`),

  /** POST /api/notices/{id}/remind {orgIds:[2,3]}（空/缺省=全部接收单位） */
  remind: (id, orgIds) => http.post(`/notices/${id}/remind`, { orgIds }),

  complete: (id) => http.post(`/notices/${id}/complete`),
  uncomplete: (id) => http.post(`/notices/${id}/uncomplete`),
  accept: (id) => http.post(`/notices/${id}/accept`),
  unitComplete: (id) => http.post(`/notices/${id}/unit-complete`),
  unitUncomplete: (id) => http.post(`/notices/${id}/unit-uncomplete`),

  // ——— 批量操作 ———
  /**
   * 统一返回 {code:0,data:{succeeded:[id...],failed:[{id,reason}]}}
   * 单次上限 200 条，超过由后端返回 code=400（前端原样提示其 message）
   */
  batchComplete: (ids) => http.post('/notices/batch/complete', { ids }),
  batchUncomplete: (ids) => http.post('/notices/batch/uncomplete', { ids }),
  /** orgIds 缺省/空 = 提醒全部接收单位 */
  batchRemind: (ids, orgIds) => http.post('/notices/batch/remind', Array.isArray(orgIds) && orgIds.length ? { ids, orgIds } : { ids }),
  batchDelete: (ids) => http.post('/notices/batch/delete', { ids }),
  batchAccept: (ids) => http.post('/notices/batch/accept', { ids }),
  batchUnitComplete: (ids) => http.post('/notices/batch/unit-complete', { ids }),
  batchUnitUncomplete: (ids) => http.post('/notices/batch/unit-uncomplete', { ids }),

  nodeDone: (id, nodeId) => http.post(`/notices/${id}/nodes/${nodeId}/done`),
  nodeUndo: (id, nodeId) => http.post(`/notices/${id}/nodes/${nodeId}/undo`),

  ackTypeChange: (id) => http.post(`/notices/${id}/ack-type-change`),

  /** POST /api/notices/purge {beforeDate:"YYYY-MM-DD"} */
  purge: (beforeDate) => http.post('/notices/purge', { beforeDate }),

  // ——— 回收站 ———

  /** GET /api/notices/recycle → [{id,title,category,nodeCount,deletedAt,deletedByName}] */
  recycleList: () => http.get('/notices/recycle'),

  /** POST /api/notices/{id}/restore → 恢复为正常通知 */
  restore: (id) => http.post(`/notices/${id}/restore`),

  /** DELETE /api/notices/{id}/purge → 物理删除，不可恢复 */
  purgeOne: (id) => http.delete(`/notices/${id}/purge`),

  // ——— 备注 / 置顶 / 提醒（全部按账号，前端不传 userId） ———

  /**
   * PUT /api/notices/{id}/remark {content}
   * **已废弃**：把「备注」并入「批注」，前端不再调用本方法（只留接口防外部脚本断链，
   * 后端内部转调 的同一逻辑）。批注请用 saveAnnotation。
   */
  saveRemark: (id, content) => http.put(`/notices/${id}/remark`, { content }),

  /**
   * PUT /api/notices/{id}/annotation {content}
   * 三种角色共用一个接口，后端按角色分流：
   *   ADMIN / HQ（中心级）→ 更新 notice.note（≤2000 字）；空内容 = 清空中心级批注
   *   DEPT / GUEST       → 自己那条 notice_annotation（level / org_id 写入时快照）；空内容 = 删除自己那条
   * 所有写入都会触发 （打回签收状态 + 挂「有改动」标记），与旧备注行为一致。
   */
  saveAnnotation: (id, content) => http.put(`/notices/${id}/annotation`, { content }),

  /**
   * POST /api/notices/{id}/urge {content}
   * 催办：**仅领导（GUEST）可写**，可重复催办（每次都新增一条记录，不覆盖），
   * content 可空、超 200 字由后端截断；不改签收状态、不写改动标记，返回与详情一致的 detailView。
   */
  urge: (id, content) => http.post(`/notices/${id}/urge`, { content }),

  /** POST /api/notices/{id}/pin → 置顶 */
  pin: (id) => http.post(`/notices/${id}/pin`),

  /** DELETE /api/notices/{id}/pin → 取消置顶 */
  unpin: (id) => http.delete(`/notices/${id}/pin`),

  /** PUT /api/notices/{id}/reminder {remindAt:"yyyy-MM-dd HH:mm"} → 设置/覆盖 */
  setReminder: (id, remindAt) => http.put(`/notices/${id}/reminder`, { remindAt }),

  /** DELETE /api/notices/{id}/reminder → 取消提醒 */
  cancelReminder: (id) => http.delete(`/notices/${id}/reminder`),

  /**
   * GET /api/notices/reminders/due → [{id, noticeId, title, remindAt}]
   * 当前账号 remind_at<=now 且 fired=0 的提醒；后端返回时即把 fired 置 1（同一条只出一次）。
   */
  dueReminders: () => http.get('/notices/reminders/due')
}

// ——— 个人记事本（主界面右侧，按账号隔离：前端不传 userId，后端取登录态） ———
export const notepadApi = {
  /** GET /api/notepad → {content, updatedAt}；无记录时 content="" / updatedAt=null */
  get: () => http.get('/notepad'),

  /** PUT /api/notepad {content} → {content, updatedAt}（upsert，不截断） */
  save: (content) => http.put('/notepad', { content }),

  /**
   * GET /api/notepad/export → .txt（UTF-8）二进制流
   * 文件名 `记事本-yyyyMMdd.txt`，从 Content-Disposition 的 filename*=UTF-8'' 解；
   * 内容为空时后端回 code=400「记事本为空」——blob 里可能是 JSON 信封，调用方需先用
   * envelopeFromBlob() 嗅探，不能把信封当文本存盘。
   */
  exportTxt: () => http.get('/notepad/export', { responseType: 'blob', timeout: 60000 })
}

// ——— 经常性工作 ———
// 提示规则由后端算（notifyAt = 约定时间 − 提前量；now >= notifyAt && !done → 置顶 + 标黄），
// 前端只渲染；后端未就绪时这里如实抛错，页面降级为空列表 + 中文提示，不白屏。
export const routineTaskApi = {
  /**
   * GET /api/routine-tasks?tab=all|due|done&enabled=1|0|all
   * → {items:[{id,title,content,cycle,period,dueDate,dueTime,dueRule,dueRuleText,dueDateResolved,
   *            notifyAt,notify,lastDoneAt,nextFrom,enabled,done,doneAt,orgName,...}], total, ...}
   * 契约 ：非 DAILY 记录的 dueDate/dueTime 由后端按 dueRule 相对今天解析，
   * 并额外返回 dueRuleText（如「每周三」）与 dueDateResolved（解析出的具体日期）。
   * 契约 ：enabled 缺省=只列启用的；显示已停用才传 all。
   * 排序由后端给（notifyAt asc），前端只做「提示中的兜底置顶 + 停用行排最后」。
   */
  list: (params) => http.get('/routine-tasks', { params: compactQuery(params) }),

  /**
   * POST /api/routine-tasks（中心/管理员）
   * 契约 ：周期 + 规则 + 时间，不再让用户选具体日期
   *   非 DAILY → {title,content,cycle,dueRule,dueTime}（dueRule 必填，如 W3 / M_END / Y_START）
   *   DAILY    → {title,content,cycle,period,dueDate,dueTime}（保留原时段 + 日期口径）
   */
  create: (payload) => http.post('/routine-tasks', payload),

  /** PUT /api/routine-tasks/{id} 同样体（中心/管理员） */
  update: (id, payload) => http.put(`/routine-tasks/${id}`, payload),

  /** DELETE /api/routine-tasks/{id}（中心/管理员） */
  remove: (id) => http.delete(`/routine-tasks/${id}`),

  /**
   * POST /api/routine-tasks/{id}/done = **完成本周期**（契约 /49.2，接收单位或中心）
   * → 返回更新后的任务：lastDoneAt=now、nextFrom=本周期日期+1、dueDateResolved=下一周期、
   *   notify=false，done 保持 0（不再表示永久结束）。
   */
  done: (id) => http.post(`/routine-tasks/${id}/done`),

  /** POST /api/routine-tasks/{id}/disable → enabled=0（中心、管理员）：停用后不再提示*/
  disable: (id) => http.post(`/routine-tasks/${id}/disable`),

  /** POST /api/routine-tasks/{id}/enable → enabled=1（中心、管理员） */
  enable: (id) => http.post(`/routine-tasks/${id}/enable`),

  /**
   * GET /api/routine-tasks/{id}/logs?limit=5 → 最近完成记录（契约 ）
   * → {taskId,title,limit,total,items:[{id,dueDate,doneAt,doneBy,title}]}（doneAt 倒序）
   */
  logs: (id, limit = 5) => http.get(`/routine-tasks/${id}/logs`, { params: { limit } })
}

// ——— 事项记录 ———
export const itemRecordApi = {
  /** GET /api/item-records → [{id,seq,dateText,item,handler,note,updatedAt}]（按行序升序） */
  list: () => http.get('/item-records'),

  /** POST /api/item-records {dateText?,item?,handler?,note?} → 追加一行，字段可全空 */
  create: (payload) => http.post('/item-records', payload),

  /** PUT /api/item-records/{id} {dateText,item,handler,note} → 更新单行 */
  update: (id, payload) => http.put(`/item-records/${id}`, payload),

  /** DELETE /api/item-records/{id} → 删除单行，后端重排 seq */
  remove: (id) => http.delete(`/item-records/${id}`)
}

/**
 * 近期事项：中心/部门/技术组各自梳理的重点事项，仅本单位可见。
 * 列表默认只回在办（archived=0），切换归档带 archived=1。
 */
export const recentItemApi = {
  /** GET /api/recent-items?archived=0|1|all&keyword=&category=&progress= → {items,total} */
  list: (params) => http.get('/recent-items', { params: compactQuery(params) }),

  /** POST /api/recent-items {title,category?,itemDate?,content?,keyPoints?,progress?} */
  create: (payload) => http.post('/recent-items', payload),

  /** PUT /api/recent-items/{id} → 部分字段更新 */
  update: (id, payload) => http.put(`/recent-items/${id}`, payload),

  /** DELETE /api/recent-items/{id} → 物理删除 */
  remove: (id) => http.delete(`/recent-items/${id}`),

  /** POST /api/recent-items/{id}/archive {archived: true|false} → 归档 / 取消归档 */
  setArchived: (id, archived) => http.post(`/recent-items/${id}/archive`, { archived })
}

// ——— 周工作安排 ———
// weekEnd 一律用后端返回的值，前端不自己算（只有后端没给时页面才用 weekStart+6 兜底）。
export const weekPlanApi = {
  /** GET /api/week-plans → [{id, weekStart, weekEnd, itemCount}]，按 weekStart 倒序 */
  list: () => http.get('/week-plans'),

  /** GET /api/week-plans/{id} → {id, weekStart, weekEnd, items:[{id,workDate,period,content,person,sortNo}]} */
  detail: (id) => http.get(`/week-plans/${id}`),

  /** POST /api/week-plans {weekStart} → 新建一周（weekEnd 由后端算 = 周一+6 天） */
  create: (weekStart) => http.post('/week-plans', { weekStart }),

  /** DELETE /api/week-plans/{id} → 删周（级联删 items） */
  remove: (id) => http.delete(`/week-plans/${id}`),

  /**
   * PUT /api/week-plans/{id}/remark {remark}
   * 只改备注，不动行数据；空字符串 = 清空。
   */
  updateRemark: (id, remark) => http.put(`/week-plans/${id}/remark`, { remark: remark == null ? '' : remark }),

  /** POST /api/week-plans/{id}/items {workDate, period, content, person} → 加一行 */
  addItem: (id, payload) => http.post(`/week-plans/${id}/items`, payload),

  /** PUT /api/week-plan-items/{itemId} {workDate, period, content, person} → 改一行 */
  updateItem: (itemId, payload) => http.put(`/week-plan-items/${itemId}`, payload),

  /** DELETE /api/week-plan-items/{itemId} → 删一行 */
  removeItem: (itemId) => http.delete(`/week-plan-items/${itemId}`),

  // ——— 周工作模板（本单位共用一套，只存「星期 × 上下午 + 内容 + 人员」） ———

  /** GET /api/week-plan-templates/mine → {id, orgId, items:[{id,weekday,period,content,person,sortNo}]} */
  templateMine: () => http.get('/week-plan-templates/mine'),

  /** POST /api/week-plan-templates/items {weekday, period, content, person} → 新增一条，返回该条 */
  templateAddItem: (body) => http.post('/week-plan-templates/items', body),

  /** PUT /api/week-plan-templates/items/{id} body 同上 → 改一条 */
  templateUpdateItem: (id, body) => http.put(`/week-plan-templates/items/${id}`, body),

  /** DELETE /api/week-plan-templates/items/{id} → 删一条 */
  templateRemoveItem: (id) => http.delete(`/week-plan-templates/items/${id}`),

  /**
   * POST /api/week-plans/{weekId}/apply-template → 把本单位模板套到该周
   * 按 weekday 映射到该周对应日期（周一=weekStart … 周日=+6），同日同时段 content 相同的跳过。
   * 返回 {inserted, skipped, weekId}
   */
  applyTemplate: (weekId) => http.post(`/week-plans/${weekId}/apply-template`),

  /**
   * GET /api/week-plans/{id}/export → .xlsx 二进制
   * 与其它导出同套路：接口要 Authorization: Bearer，必须走 axios + responseType:'blob'，
   * 文件名取 Content-Disposition 的 filename*=UTF-8''（后端给的是中文名）。
   */
  export: (id) => http.get(`/week-plans/${id}/export`, { responseType: 'blob', timeout: 300000 }),

  /** POST /api/week-plans/export {ids:[1,2]} → 一个 xlsx，每周一个 sheet */
  exportSelected: (ids) =>
    http.post('/week-plans/export', { ids }, { responseType: 'blob', timeout: 300000 }),

  /** GET /api/week-plans/export-all → 当前账号全部周（同上，每周一个 sheet） */
  exportAll: () => http.get('/week-plans/export-all', { responseType: 'blob', timeout: 300000 }),

  /** GET /api/week-plans/export-range?from=&to= → 与 [from,to] 有交集的周 */
  exportRange: (from, to) =>
    http.get('/week-plans/export-range', { params: { from, to }, responseType: 'blob', timeout: 300000 })
}

// ——— 公差勤务统计 ———
export const dutyStatApi = {
  /** GET /api/duty-stats?keyword=&unit=&dutyType=&sort=&order= → 全部行（含 ownerUserId） */
  list: (params) => http.get('/duty-stats', { params: compactQuery(params) }),

  /** POST /api/duty-stats {unit,dutyType,person,timeText,note} */
  create: (payload) => http.post('/duty-stats', payload),

  /** PUT /api/duty-stats/{id} 同样体（越权后端返回 code=403） */
  update: (id, payload) => http.put(`/duty-stats/${id}`, payload),

  /** DELETE /api/duty-stats/{id}（越权后端返回 code=403） */
  remove: (id) => http.delete(`/duty-stats/${id}`)
}

// ——— 参会任务统计表 ———
// 数据按组织隔离，前端不传 orgId（后端取登录态）；筛选口径见 26.3。
export const attendApi = {
  /** GET /api/attend/persons → [{id,name,sortNo}] */
  persons: () => http.get('/attend/persons'),

  /** POST /api/attend/persons {name} → 新增（同名 code=409） */
  addPerson: (name) => http.post('/attend/persons', { name }),

  /** DELETE /api/attend/persons/{id} → 软删（历史记录的 person_name 冗余保留） */
  removePerson: (id) => http.delete(`/attend/persons/${id}`),

  /**
   * GET /api/attend/records?type=MEETING|TASK&keyword=&onlyWithRecords=true&from=&to=
   * → {persons:[{id,name}], dates:[...], records:[...], minDate, maxDate}
   * dates 由后端按 minDate→maxDate 逐日连续生成，前端不自己补中间日期。
   */
  records: (params) => http.get('/attend/records', { params: compactQuery(params) }),

  /** POST /api/attend/records {personId,startDate,endDate,type,content} */
  createRecord: (payload) => http.post('/attend/records', payload),

  /** PUT /api/attend/records/{id} 同样体 */
  updateRecord: (id, payload) => http.put(`/attend/records/${id}`, payload),

  /** DELETE /api/attend/records/{id} → 硬删（本表不进回收站） */
  removeRecord: (id) => http.delete(`/attend/records/${id}`),

  /**
   * GET /api/attend/export → .xlsx（参数同 records，遵循当前筛选）
   * 下载必须走 axios + responseType:'blob'：接口要 Authorization: Bearer，<a href> 带不上 token。
   */
  export: (params) => http.get('/attend/export', { params: compactQuery(params), responseType: 'blob', timeout: 300000 })
}

// ——— 账号 ———
export const userApi = {
  list: () => http.get('/users'),
  create: (payload) => http.post('/users', payload),
  update: (id, payload) => http.put(`/users/${id}`, payload),
  remove: (id) => http.delete(`/users/${id}`)
}

// ——— 组织 ———
export const orgApi = {
  list: () => http.get('/orgs'),
  create: (payload) => http.post('/orgs', payload),
  update: (id, payload) => http.put(`/orgs/${id}`, payload),
  remove: (id) => http.delete(`/orgs/${id}`)
}

// ——— AI 配置 ———
export const aiConfigApi = {
  get: () => http.get('/ai-config'),
  update: (payload) => http.put('/ai-config', payload),
  test: () => http.post('/ai-config/test')
}

// ——— 备份 ———
export const backupApi = {
  /**
   * GET /api/backups/status → 备份运行配置与 mysqldump 探测
   * {enabled, intervalSeconds, quietStartHour, quietEndHour, inQuietPeriod,
   *  mysqldumpAvailable, mysqldumpPath, detectMessage}
   */
  status: () => http.get('/backups/status'),

  /** GET /api/backups?period=yyyy-MM → 备份记录（不传 period 为最近 30 条，period 为该月全部） */
  list: (params) => http.get('/backups', { params: compactQuery(params) }),

  /** GET /api/backups/months → [{period, dailyCount, hasMonthly, manualCount, totalBytes, retain, lastBackupAt}] */
  months: () => http.get('/backups/months'),

  /** POST /api/backups/months/{period}/retain {retain:true|false} → 设置/取消该月留存保护 */
  setRetain: (period, retain) => http.post(`/backups/months/${period}/retain`, { retain: !!retain }),

  /** DELETE /api/backups/months/{period} → 删除该月目录与对应记录（retain=1 时后端拒绝） */
  removeMonth: (period) => http.delete(`/backups/months/${period}`),

  /** POST /api/backups/manual → 立即 dump 到 manual-<ts>.sql.gz（不覆盖，永久留存） */
  manual: () => http.post('/backups/manual'),

  /** POST /api/backups/run → 刷新最新快照 rolling.sql.gz（原语义） */
  run: () => http.post('/backups/run'),

  /** POST /api/backups/yearly → 年度快照（已存在不覆盖） */
  yearly: () => http.post('/backups/yearly')
}

// ——— 值班日记导出 ———
// 与 导出同套路：必须走 axios + responseType:'blob'（接口要 Authorization: Bearer），
// 再 createObjectURL 触发下载；文件名从 Content-Disposition 解析。
export const diaryApi = {
  /** GET /api/diary/export → .docx 二进制流（date 可选，指定导出哪一天） */
  export: (date) =>
    http.get('/diary/export', { params: date ? { date } : {}, responseType: 'blob', timeout: 300000 })
}

// ——— 数据导出 ———
// 下载必须走 axios + responseType:'blob' 再 createObjectURL：
// 接口要求 Authorization: Bearer，<a href> 直接跳不会带 token。
export const exportApi = {
  /** GET /api/export/tables → [{name,label,rows}] */
  tables: () => http.get('/export/tables'),

  /** GET /api/export/table?name=notice → CSV 二进制（含 BOM） */
  table: (name) => http.get('/export/table', { params: { name }, responseType: 'blob', timeout: 300000 }),

  /** GET /api/export/all.zip → ZIP */
  allZip: () => http.get('/export/all.zip', { responseType: 'blob', timeout: 600000 }),

  /**
   * POST /api/export/ticket → {ticket, expiresInSec}
   * 一次性、120 秒过期、绑定当前 userId。用于浏览器原生导航下载：
   * 下载管理器（IDM/迅雷）会拦 .zip/.csv 的 XHR 并伪造 204，拿不到文件；
   * 原生导航带不了 Authorization 头，所以改用 ?ticket= 兜底。
   */
  ticket: () => http.post('/export/ticket')
}

// ——— 人员管理 ———
// 后端尚未实现，页面在每个调用点都做了兜底（404/500/网络不通 → 本地兜底数据 + 横幅提示），
// 接口就绪后无需改前端即可自动切回真实数据。
export const personApi = {
  /** GET /api/persons?orgId=&keyword=&page=&size= */
  list: (params) => http.get('/persons', { params: compactQuery(params) }),

  /** POST /api/persons（中心/管理员） */
  create: (payload) => http.post('/persons', payload),

  /** PUT /api/persons/{id}（中心/管理员） */
  update: (id, payload) => http.put(`/persons/${id}`, payload),

  /** DELETE /api/persons/{id} → 软删 */
  remove: (id) => http.delete(`/persons/${id}`),

  /** GET /api/persons/columns → 列定义（含 isCustom 的自定义列） */
  columns: () => http.get('/persons/columns'),

  /** POST /api/persons/columns {label, visibleDefault, isCustom} → {id,key,label,isCustom} */
  addColumn: (payload) => http.post('/persons/columns', payload),

  updateColumn: (id, payload) => http.put(`/persons/columns/${id}`, payload),

  removeColumn: (id) => http.delete(`/persons/columns/${id}`),

  /**
   * GET /api/persons/export → .xlsx（表头=当前显示列）
   * 必须走 axios + responseType:'blob'：接口要 Authorization: Bearer，<a href> 带不上 token。
   */
  export: (params) =>
    http.get('/persons/export', { params: compactQuery(params), responseType: 'blob', timeout: 300000 }),

  /**
   * POST /api/persons/import（multipart：file + orgId）
   * → {inserted, updated, skipped, errors:[{row,reason}]}
   * orgId 是归属单位，后端按 orgId + 证件号 upsert。
   */
  import: (file, orgId, onProgress) => {
    const fd = new FormData()
    fd.append('file', file)
    if (orgId !== null && orgId !== undefined && orgId !== '') fd.append('orgId', String(orgId))
    return http.post('/persons/import', fd, {
      headers: { 'Content-Type': 'multipart/form-data' },
      timeout: 300000,
      onUploadProgress: onProgress
    })
  }
}

export const personStatusApi = {
  /**
   * GET /api/person-status?orgId=&category=&types=&from=&to=&keyword=&backed=&phase=
   * phase=active（默认，现在有变动）| upcoming（未到时间）| all（不按相位过滤）；
   * 与 backed / reviewStatus / category 等筛选可叠加。接口忽略该参数时前端自动退化为本地分档。
   */
  list: (params) => http.get('/person-status', { params: compactQuery(params) }),

  /**
   * GET /api/person-status/rate?orgId=&date=yyyy-MM-dd → 在位率统计
   * → {date, total:{total,inPlace,rate}, officer:{...}, soldier:{...}}
   * rate 为一位小数百分比（后端 HALF_UP），total=0 时 0.0。
   */
  rate: (params) => http.get('/person-status/rate', { params: compactQuery(params) }),

  create: (payload) => http.post('/person-status', payload),

  update: (id, payload) => http.put(`/person-status/${id}`, payload),

  remove: (id) => http.delete(`/person-status/${id}`),

  /** POST /api/person-status/{id}/approve → APPROVED（仅中心/管理员，） */
  approve: (id) => http.post(`/person-status/${id}/approve`),

  /** POST /api/person-status/{id}/reject body {note} → REJECTED + 退回原因（note 必填，） */
  reject: (id, note) => http.post(`/person-status/${id}/reject`, { note }),

  /**
   * POST /api/person-status/{id}/back → 归队确认
   * backed=1、backed_at=now、backed_by=当前账号；该记录随即从默认列表消失。
   */
  back: (id) => http.post(`/person-status/${id}/back`),

  /** POST /api/person-status/{id}/unback → 撤销归队；未归队的记录后端回 409。 */
  unback: (id) => http.post(`/person-status/${id}/unback`),

  /**
   * GET /api/person-status/backed?days=30&orgId= → 最近归队记录
   * → {days, since, total, items:[{id,personName,position,typeText,location,
   *    leaveTime,returnTime,backedAt,backedByName,orgName}]}，按 backedAt 倒序。
   */
  backed: (params) => http.get('/person-status/backed', { params: compactQuery(params) }),

  /**
   * GET /api/person-status/yearly?year=&orgId= → 全年状态统计
   * → {year, summary:{records,persons,totalDays}, byType:[], byPersonType:[], byPerson:[{...,detail:[]}]}
   */
  yearly: (params) => http.get('/person-status/yearly', { params: compactQuery(params) }),

  /** GET /api/person-status/yearly/export?year=&orgId= → .xlsx 两个 sheet*/
  yearlyExport: (params) =>
    http.get('/person-status/yearly/export', {
      params: compactQuery(params),
      responseType: 'blob',
      timeout: 300000
    }),

  /** GET /api/person-status/export → .xlsx（表头与导入一致，） */
  export: (params) =>
    http.get('/person-status/export', { params: compactQuery(params), responseType: 'blob', timeout: 300000 }),

  /**
   * POST /api/person-status/import?orgId=（multipart：file）
   * → {inserted, updated, skipped, errors:[{row, reason}]}
   * 匹配键＝**姓名**（本单位名册内唯一匹配）；接口未就绪时调用方走本地 CSV 兜底。
   */
  import: (file, orgId, onProgress) => {
    const fd = new FormData()
    fd.append('file', file)
    return http.post('/person-status/import', fd, {
      params: compactQuery({ orgId }),
      headers: { 'Content-Type': 'multipart/form-data' },
      timeout: 300000,
      onUploadProgress: onProgress
    })
  }
}

