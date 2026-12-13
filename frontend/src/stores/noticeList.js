import { defineStore } from 'pinia'

/**
 * 列表「观看位置」状态：只活在内存里（不写 localStorage / sessionStorage）。
 * 例外：**列宽**（colOverrides）会持久化到 localStorage —— 用户要求「拖一次以后都不变」，
 * 其余 Tab / 筛选 / 页码 / 滚动位置仍然刷新即回默认。
 * 作用：详情、编辑页返回列表（含浏览器后退）时恢复 Tab、筛选、页码、滚动位置、列宽。
 * F5 / 重新进入 → store 重建 → 全部回默认（用户明确要求，不要持久化）。
 */
/**：列宽单独持久化（与浏览状态分开存，互不影响） */
const WIDTH_KEY = 'duty_notice_col_widths'

function readWidths() {
  try {
    const o = JSON.parse(localStorage.getItem(WIDTH_KEY) || '{}')
    return o && typeof o === 'object' ? o : {}
  } catch (e) {
    return {}
  }
}

function writeWidths(o) {
  try {
    localStorage.setItem(WIDTH_KEY, JSON.stringify(o))
  } catch (e) {
    /* 写不进去只是不记忆 */
  }
}

export const LIST_DEFAULTS = {
  tab: 'all',
  workTypes: [],
  view: 'simple',
  sort: 'createdAt',
  order: 'desc',
  keyword: '',
  page: 1,
  size: 50
}

export const useNoticeListStore = defineStore('noticeList', {
  state: () => ({
    ...LIST_DEFAULTS,
    workTypes: [],
    /** 离开列表时的滚动位置（window.scrollY） */
    scrollTop: 0,
    /** 用户拖拽过的列宽覆盖：{ title: 320, node: 210, ... } */
    colOverrides: readWidths(),
    /**
     * 记事本面板开合：null = 用户还没选过（按窗口宽度自适应），true/false = 用户明确选过。
     * 放在 store 里而不是组件内的模块级变量：面板一开一合会改变文档高度，
     * 从详情页返回时若能保持原状态，滚动位置才落得回原处（否则 3049 → 2788 的高度变化会截断滚动）。
     */
    notepadOpen: null,
    /** 是否已经进来过（第一次进入不恢复滚动，避免恢复成一个空页面的 0） */
    visited: false,
    /**
     * 本页已打开过详情的通知 id。
     * 后端打开详情会删掉本账号的 notice_changed 行；此处再兜一层本地置 false，
     * 保证「返回列表 → 标签消失」不依赖接口时序（store 只活在内存，F5 自然清空）。
     */
    changedCleared: []
  }),
  actions: {
    saveFilters(patch) {
      Object.assign(this, patch)
      this.visited = true
    },
    saveScroll(top) {
      const v = Number(top)
      this.scrollTop = Number.isFinite(v) && v > 0 ? Math.round(v) : 0
    },
    setNotepadOpen(open) {
      this.notepadOpen = !!open
    },
    setColWidth(key, width) {
      const w = Math.round(Number(width))
      if (key && Number.isFinite(w) && w > 0) {
        this.colOverrides[key] = w
        writeWidths(this.colOverrides)
      }
    },
    /** 记下「已打开过详情」的通知 id（「有改动」标签本地消失） */
    markChangedCleared(id) {
      const n = Number(id)
      if (Number.isFinite(n) && !this.changedCleared.includes(n)) this.changedCleared.push(n)
    },
    reset() {
      // 供「重置列宽」使用：清掉拖拽覆盖，回默认宽度
      this.colOverrides = {}
      writeWidths({})
    }
  }
})
