/**
 * 增补 v2 第 34.5 节：按作息动态取值的轮询调度器。
 *
 * 三个能力：
 *  1. pollIntervalMs(now) —— 纯函数，给定时刻算出「现在该隔多久轮询」（0 = 夜间静默，不发请求）
 *  2. createAdaptivePoller({...}) —— 60 秒调度检查定时器重算间隔，间隔变了就重建数据定时器，
 *     所以 11:59 → 12:00 这种跨时段切换不需要刷新页面
 *  3. 静默期不发数据请求，但 refreshNow()（用户手动点「刷新」/切回前台）仍然照拉
 *
 * 时钟与定时器都可注入，便于用假时钟验证（见 .tmp/verify-poll.mjs）。
 */
import { POLL_WINDOWS, SCHEDULE } from '../constants/schedule.js'

/** "HH:mm" → 当天秒数 */
export function toSeconds(hhmm) {
  const [h, m] = String(hhmm).split(':').map((n) => parseInt(n, 10) || 0)
  return h * 3600 + m * 60
}

function secondsOfDay(now) {
  return now.getHours() * 3600 + now.getMinutes() * 60 + now.getSeconds()
}

/** 命中的时段；全天没命中返回 null（理论上不会，表已覆盖 24 小时） */
export function pollWindowFor(now = new Date()) {
  const secs = secondsOfDay(now)
  for (const w of POLL_WINDOWS) {
    const from = toSeconds(w.from)
    const to = toSeconds(w.to)
    const inside = from < to ? secs >= from && secs < to : secs >= from || secs < to
    if (inside) return w
  }
  return null
}

/** 当前该用的轮询间隔（毫秒）；0 = 夜间静默，不发请求 */
export function pollIntervalMs(now = new Date()) {
  const w = pollWindowFor(now)
  return w ? w.ms : 0
}

/** 状态行文案 */
export function pollIntervalText(ms) {
  if (!ms) return '夜间静默（01:00–07:00）不自动刷新，可手动刷新或切回前台拉取'
  return `每 ${Math.round(ms / 1000)} 秒自动刷新，页面不可见时暂停`
}

/**
 * 自适应轮询器。
 * @param {object} o
 * @param {Function} o.run            实际拉取（不发请求就把自己挡住，这里是唯一出口）
 * @param {Function} [o.now]          取当前时间，默认 () => new Date()
 * @param {Function} [o.isPaused]     暂停条件（页面不可见），默认永不暂停
 * @param {number}   [o.checkMs]      调度检查间隔，默认 SCHEDULE.CHECK_MS（60 秒）
 * @param {Function} [o.onIntervalChange] 间隔变化回调，用于刷新状态行文案
 * @param {object}   [o.timers]       {set, clear}，默认 setTimeout/clearTimeout（可注入假时钟）
 */
export function createAdaptivePoller(options = {}) {
  const {
    run,
    now = () => new Date(),
    isPaused = () => false,
    checkMs = SCHEDULE.CHECK_MS,
    onIntervalChange = () => {},
    timers = { set: (fn, ms) => setTimeout(fn, ms), clear: (id) => clearTimeout(id) }
  } = options

  let dataTimer = null
  let checkTimer = null
  let intervalMs = null
  let stopped = true
  /** 自动轮询实际发出的请求次数（静默期必须保持为 0） */
  let ticks = 0
  /** 手动/唤醒触发的拉取次数（静默期也允许） */
  let forced = 0

  function clearData() {
    if (dataTimer !== null) {
      timers.clear(dataTimer)
      dataTimer = null
    }
  }

  function clearCheck() {
    if (checkTimer !== null) {
      timers.clear(checkTimer)
      checkTimer = null
    }
  }

  /** 数据定时器：先重排下一次，再执行，保证节奏稳定 */
  function armData() {
    clearData()
    if (stopped || intervalMs === null || intervalMs <= 0) return // 静默期：不排定时器 = 不发请求
    dataTimer = timers.set(() => {
      dataTimer = null
      armData()
      if (stopped || isPaused()) return
      ticks += 1
      run()
    }, intervalMs)
  }

  function armCheck() {
    clearCheck()
    if (stopped) return
    checkTimer = timers.set(() => {
      checkTimer = null
      if (stopped) return
      recompute()
      armCheck()
    }, checkMs)
  }

  /** 重算当前间隔；变了就重建数据定时器。返回新间隔 */
  function recompute() {
    const next = pollIntervalMs(now())
    if (next !== intervalMs) {
      intervalMs = next
      armData()
      onIntervalChange(next)
    }
    return intervalMs
  }

  return {
    start() {
      // 幂等：重复调用（如切 Tab 回来又触发一次）不能留下第二个调度检查定时器
      clearData()
      clearCheck()
      stopped = false
      intervalMs = null
      recompute()
      armCheck()
      return intervalMs
    },
    stop() {
      stopped = true
      clearData()
      clearCheck()
    },
    recompute,
    /** 手动刷新/切回前台：不受静默期限制 */
    refreshNow() {
      forced += 1
      run()
    },
    get intervalMs() {
      return intervalMs
    },
    get ticks() {
      return ticks
    },
    get forced() {
      return forced
    }
  }
}
