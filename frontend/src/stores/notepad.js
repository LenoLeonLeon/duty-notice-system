import { defineStore } from 'pinia'
import { notepadApi } from '../api/index.js'

/**
 * 增补 v2 第 35.2 节：记事本只有一份数据（GET/PUT /api/notepad，按账号隔离）。
 * 通知列表右侧的浮窗记事本（NotepadPanel）与事项记录页顶部的记事本区共用这个 store，
 * 所以「改一处，另一处同步」——同一份内存内容 + 同一套保存逻辑，不做两套数据。
 *
 * store 只活在内存（F5 重建后重新 GET），与列表观看位置同一套思路。
 */
export const useNotepadStore = defineStore('notepad', {
  state: () => ({
    /** 当前编辑内容（两个入口共用的唯一真源） */
    content: '',
    /** 最近一次成功落盘的内容：判断「有没有变化要存」 */
    lastSaved: '',
    /** 后端 updatedAt（"yyyy-MM-dd HH:mm:ss"） */
    updatedAt: null,
    /** 是否已从后端拉过一次（避免每次进页面都重复 GET） */
    loaded: false,
    /** 正在拉取（防止两个入口同时 GET） */
    loading: false,
    /** 读取失败提示（保存失败由各入口自己提示，因为要带「自动重试」语义） */
    loadError: ''
  }),
  getters: {
    /** 最后保存时间（时分秒），没保存过返回空串 */
    savedClock: (s) => {
      const m = String(s.updatedAt || '').match(/(\d{2}:\d{2}:\d{2})/)
      return m ? m[1] : ''
    },
    hasContent: (s) => s.content.trim().length > 0
  },
  actions: {
    setContent(text) {
      this.content = text == null ? '' : String(text)
    },
    markSaved(text, updatedAt) {
      this.content = text == null ? '' : String(text)
      this.lastSaved = this.content
      this.updatedAt = updatedAt || this.updatedAt
    },
    async fetch(force = false) {
      if (this.loading) return this.content
      if (this.loaded && !force) return this.content
      this.loading = true
      this.loadError = ''
      try {
        const res = await notepadApi.get()
        // 拉取期间用户可能已经开始打字：只有内容没被动过才覆盖
        if (this.content === this.lastSaved) this.content = (res && res.content) || ''
        this.lastSaved = (res && res.content) || ''
        this.updatedAt = (res && res.updatedAt) || null
        this.loaded = true
      } catch (e) {
        this.loadError = (e && e.message) || '未知错误'
      } finally {
        this.loading = false
      }
      return this.content
    },
    /** 落盘：成功返回 updatedAt，失败抛错给调用方（各入口自己提示/重试） */
    async save(text) {
      const snapshot = text == null ? this.content : String(text)
      const res = await notepadApi.save(snapshot)
      this.markSaved(snapshot, res && res.updatedAt)
      return this.updatedAt
    }
  }
})
