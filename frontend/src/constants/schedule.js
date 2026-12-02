/**
 * 增补 v2 第 34.5 节：按作息分档的定时策略（前端同一份常量）。
 *
 * 时段边界「含头不含尾」：12:00:00 起算休息时间。
 * 前端通知列表轮询、未来任何按作息调度的刷新都从这里取值；
 * 后端 app.schedule.* 用同一套口径（01:00–07:00 夜间静默）。
 *
 * 以后要改作息，只改这张表，不要把时间写死在页面里。
 */
export const SCHEDULE = {
  /** 工作时间：15 秒 */
  WORK_MS: 15000,
  /** 休息时间：60 秒 */
  REST_MS: 60000,
  /** 夜间静默：0 = 停止自动刷新（只允许手动刷新/切回前台拉取） */
  SILENT_MS: 0,
  /** 调度检查定时器：每 60 秒重算一次当前该用哪个间隔（跨时段自动切换） */
  CHECK_MS: 60000
}

/**
 * 时段表（24 小时全覆盖，按顺序匹配，命中即返回）。
 * from > to 表示跨零点（如 18:00–01:00）。
 */
export const POLL_WINDOWS = [
  { from: '08:00', to: '12:00', ms: SCHEDULE.WORK_MS, label: '工作时间' },
  { from: '14:00', to: '18:00', ms: SCHEDULE.WORK_MS, label: '工作时间' },
  { from: '12:00', to: '14:00', ms: SCHEDULE.REST_MS, label: '休息时间' },
  { from: '18:00', to: '01:00', ms: SCHEDULE.REST_MS, label: '休息时间' },
  { from: '07:00', to: '08:00', ms: SCHEDULE.REST_MS, label: '休息时间' },
  { from: '01:00', to: '07:00', ms: SCHEDULE.SILENT_MS, label: '夜间静默' }
]
