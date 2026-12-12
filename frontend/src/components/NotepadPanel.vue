<template>
  <aside v-if="open" class="notepad" :style="{ width: width + 'px' }" aria-label="记事本">
    <!-- 左边缘拖拽手柄：拖动改宽度，双击恢复 300px -->
    <div
      class="np-resize"
      role="separator"
      aria-orientation="vertical"
      title="拖动调整宽度（双击恢复 300px）"
      data-testid="notepad-resize"
      @pointerdown="onResizeStart"
      @dblclick="resetWidth"
    ></div>
    <div class="np-head">
      <span class="np-title">记事本</span>
      <span class="np-status" :class="'is-' + status">{{ statusText }}</span>
      <!-- 导出 txt（空记事本禁用并提示「记事本为空」） -->
      <button
        class="np-export"
        type="button"
        data-testid="notepad-export"
        :disabled="!hasContent || exporting"
        :title="hasContent ? '导出为 txt 文件' : '记事本为空'"
        @click="onExport"
      >
        {{ exporting ? '导出中…' : '导出 txt' }}
      </button>
      <button class="np-toggle" type="button" title="收起记事本" @click="collapse">›</button>
    </div>
    <!--：记事本改用富文本编辑器（加粗 / 底色 / 分割线 / 清除格式），数据仍走同一个 content -->
    <NotepadEditor
      ref="edRef"
      v-model="content"
      class="np-editor-host"
      placeholder="随手记点什么…（打字自动保存，不用点保存）"
      @update:model-value="onInput"
      @blur="onBlur"
    />
    <div v-if="errorText" class="np-error">{{ errorText }}</div>
  </aside>

  <aside v-else class="notepad-collapsed" title="展开记事本" @click="expand">
    <span class="np-vert">记事本</span>
    <span class="np-caret">‹</span>
  </aside>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { notepadApi } from '../api/index.js'
import { TOKEN_KEY } from '../api/http.js'
import { nowClock } from '../utils/time.js'
import { filenameFromDisposition, saveBlob, envelopeFromBlob } from '../utils/download.js'
import { useNoticeListStore } from '../stores/noticeList.js'
import { useNotepadStore } from '../stores/notepad.js'
import { useAuthStore } from '../stores/auth.js'
import NotepadEditor from './NotepadEditor.vue'

/* ————— 记事本宽度：可拖动，按账号记 localStorage ————— */
const auth = useAuthStore()
const DEFAULT_WIDTH = 300
const MIN_WIDTH = 240
const MAX_WIDTH = 520
/** 不超过视口 40%：拖太宽会把主区挤没，也会压出横向滚动条 */
function maxAllowedWidth() {
  return Math.max(MIN_WIDTH, Math.min(MAX_WIDTH, Math.round(window.innerWidth * 0.4)))
}
function clampWidth(v) {
  const n = Number(v)
  if (!Number.isFinite(n)) return DEFAULT_WIDTH
  return Math.min(maxAllowedWidth(), Math.max(MIN_WIDTH, Math.round(n)))
}
function widthKey() {
  return `notepad.width.v1.${auth.user?.username || 'anon'}`
}
const width = ref(DEFAULT_WIDTH)
const dragging = ref(false)
let dragStartX = 0
let dragStartWidth = 0

function loadWidth() {
  try {
    const raw = localStorage.getItem(widthKey())
    width.value = raw ? clampWidth(raw) : DEFAULT_WIDTH
  } catch (e) {
    width.value = DEFAULT_WIDTH
  }
}

function persistWidth() {
  try {
    localStorage.setItem(widthKey(), String(width.value))
  } catch (e) {
    /* 隐私模式写不进去：只是不记忆，不影响使用 */
  }
}

function onResizeStart(e) {
  if (e && e.button !== 0) return
  if (e && typeof e.preventDefault === 'function') e.preventDefault()
  dragging.value = true
  dragStartX = e.clientX
  dragStartWidth = width.value
  // 用 pointer 事件 + 指针捕获：鼠标在面板外、甚至窗口外松开也能收到 pointerup，
  // 否则 body 上的 col-resize 光标会一直挂着，看上去像「鼠标不见了」
  try {
    if (e.pointerId != null) e.currentTarget.setPointerCapture(e.pointerId)
  } catch (err) {
    /* 不支持指针捕获就退回 window 监听 */
  }
  window.addEventListener('pointermove', onResizeMove)
  window.addEventListener('pointerup', onResizeEnd)
  window.addEventListener('pointercancel', onResizeEnd)
  window.addEventListener('blur', onResizeEnd)
  document.body.style.userSelect = 'none'
  document.body.style.cursor = 'col-resize'
}

function onResizeMove(e) {
  if (!dragging.value) return
  // 手柄在左边缘：鼠标左移 → 变宽
  width.value = clampWidth(dragStartWidth - (e.clientX - dragStartX))
}

function onResizeEnd() {
  window.removeEventListener('pointermove', onResizeMove)
  window.removeEventListener('pointerup', onResizeEnd)
  window.removeEventListener('pointercancel', onResizeEnd)
  window.removeEventListener('blur', onResizeEnd)
  document.body.style.userSelect = ''
  document.body.style.cursor = ''
  if (!dragging.value) return
  dragging.value = false
  persistWidth()
}

/** 双击手柄恢复默认 300px */
function resetWidth() {
  width.value = DEFAULT_WIDTH
  persistWidth()
}

/** 视口变窄时把宽度重新夹到 40% 以内（否则会挤页面） */
function onWinResize() {
  const next = clampWidth(width.value)
  if (next !== width.value) {
    width.value = next
    persistWidth()
  }
}

/** 宽屏（≥1600）默认展开，窄屏默认折叠留 36px 竖条 */
const DEFAULT_OPEN_MIN_WIDTH = 1600
/** 打字防抖 800ms */
const DEBOUNCE_MS = 800
/** 保存失败后的自动重试间隔（接口恢复后内容自动补存） */
const RETRY_MS = 5000

// 开合状态放进 noticeList store（只活在内存、不写 localStorage）：
// 组件会随路由卸载重建，模块级变量在重建后靠不住；store 与其它列表状态同一份，
// 从详情返回时面板保持原开合 → 文档高度不变 → 滚动位置才落得回原处。
const listStore = useNoticeListStore()

/** null = 用户还没选过，按窗口宽度自适应；一旦点过开/合就记住用户的选择 */
const open = computed({
  get: () =>
    listStore.notepadOpen === null ? window.innerWidth >= DEFAULT_OPEN_MIN_WIDTH : listStore.notepadOpen,
  set: (v) => listStore.setNotepadOpen(!!v)
})

const edRef = ref(null)
/**
 * 正文与「已保存内容」都放进 notepad store ——
 * 事项记录页顶部的记事本区与本浮窗共用同一份数据，改一处另一处同步。
 */
const np = useNotepadStore()
const content = computed({
  get: () => np.content,
  set: (v) => np.setContent(v)
})
const status = ref('idle') // idle | saving | saved | error
const savedClock = ref('')
const errorText = ref('')

/** 导出中：按钮 loading，防连点 */
const exporting = ref(false)
/** 空记事本 → 导出按钮禁用并提示「记事本为空」 */
/**：内容可能是 HTML，判断「有没有字」要去掉标签再判 */
function plainOf(html) {
  return String(html || '')
    .replace(/<br\s*\/?>/gi, '\n')
    .replace(/<\/(div|p|li)>/gi, '\n')
    .replace(/<[^>]*>/g, '')
    .replace(/&nbsp;/g, ' ')
}
const hasContent = computed(() => plainOf(content.value).trim().length > 0)

/** 最近一次成功保存到服务端的文本（放在 store 里，与事项记录页共用一个口径） */
let debounceTimer = null
let retryTimer = null
let focusTimer = null
let saving = false
let pendingSave = false
let lastErrorCode = null

const statusText = ref('')

function refreshStatusText() {
  if (status.value === 'saving') statusText.value = '保存中…'
  else if (status.value === 'saved') statusText.value = `已保存 ${savedClock.value}`
  else if (status.value === 'error') statusText.value = '保存失败'
  else statusText.value = '未输入'
}

function setStatus(next, clock) {
  status.value = next
  if (clock) savedClock.value = clock
  refreshStatusText()
}

/** 后端 updatedAt = "yyyy-MM-dd HH:mm:ss"；取时分秒，拿不到就用本地当前时刻 */
function clockOf(updatedAt) {
  const m = String(updatedAt || '').match(/(\d{2}:\d{2}:\d{2})/)
  return m ? m[1] : nowClock()
}

function expand() {
  open.value = true
  // 等面板渲染出来再聚焦；定时器记在 focusTimer 上，卸载时一并清掉
  if (focusTimer) clearTimeout(focusTimer)
  focusTimer = setTimeout(() => {
    focusTimer = null
    if (edRef.value) edRef.value.focus()
  }, 30)
}

function collapse() {
  flush()
  open.value = false
}

function clearTimers() {
  if (debounceTimer) clearTimeout(debounceTimer)
  if (retryTimer) clearTimeout(retryTimer)
  if (focusTimer) clearTimeout(focusTimer)
  debounceTimer = null
  retryTimer = null
  focusTimer = null
}

function onInput() {
  setStatus('saving') // 立刻让用户看到「正在保存」，实际请求在防抖后发出
  if (debounceTimer) clearTimeout(debounceTimer)
  debounceTimer = setTimeout(() => {
    debounceTimer = null
    save()
  }, DEBOUNCE_MS)
}

/** 失焦立即保存 */
function onBlur() {
  flush()
}

/** 有防抖挂起就立刻发出去（失焦 / 收起面板 / 卸载） */
function flush() {
  if (debounceTimer) {
    clearTimeout(debounceTimer)
    debounceTimer = null
    save()
  }
}

async function save() {
  const snapshot = content.value
  // 与前一次成功保存的文本一致 → 没必要打接口
  if (snapshot === np.lastSaved) {
    if (status.value === 'saving') setStatus('saved', savedClock.value || nowClock())
    return
  }
  if (saving) {
    pendingSave = true
    return
  }
  saving = true
  lastErrorCode = null
  setStatus('saving')
  errorText.value = ''
  try {
    const updatedAt = await np.save(snapshot)
    setStatus('saved', clockOf(updatedAt))
    if (retryTimer) {
      clearTimeout(retryTimer)
      retryTimer = null
    }
  } catch (e) {
    lastErrorCode = e && (e.code || e.status)
    setStatus('error')
    // 关键：只提示，绝不清空本地输入；接口恢复后自动补存
    errorText.value = `保存失败：${(e && e.message) || '未知错误'}（内容已留在本页，恢复后自动重试）`
    if (lastErrorCode !== 401) scheduleRetry()
  } finally {
    saving = false
    if (pendingSave) {
      pendingSave = false
      save()
    }
  }
}

function scheduleRetry() {
  if (retryTimer) clearTimeout(retryTimer)
  retryTimer = setTimeout(() => {
    retryTimer = null
    if (document.visibilityState === 'visible') save()
    else scheduleRetry()
  }, RETRY_MS)
}

/**
 * 导出记事本为 .txt。
 * 必须走 axios + responseType:'blob'（接口要 Authorization: Bearer，<a href> 直跳带不了 token），
 * 再用 createObjectURL 触发下载；文件名优先取 Content-Disposition 的 filename*=UTF-8''。
 * 后端「记事本为空」时回的是 code=400 的 JSON 信封（被包成 blob），先嗅首字节再决定是否存盘。
 */
function todayStamp() {
  const d = new Date()
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}${p(d.getMonth() + 1)}${p(d.getDate())}`
}

async function onExport() {
  if (!hasContent.value) {
    ElMessage.info('记事本为空')
    return
  }
  if (exporting.value) return
  exporting.value = true
  try {
    const res = await notepadApi.exportTxt()
    const blob = res && res.data instanceof Blob ? res.data : res
    const envelope = await envelopeFromBlob(blob)
    if (envelope) {
      // 业务错误（如 code=400「记事本为空」）：不存盘，只提示后端原话
      ElMessage.error(envelope.message || '导出失败')
      return
    }
    const disposition = res && res.headers ? res.headers['content-disposition'] : ''
    const filename = filenameFromDisposition(disposition, `记事本-${todayStamp()}.txt`)
    saveBlob(blob, filename)
    ElMessage.success(`已导出 ${filename}`)
  } catch (e) {
    ElMessage.error(`导出失败：${(e && e.message) || '未知错误'}`)
  } finally {
    exporting.value = false
  }
}

async function load() {
  await np.fetch(true)
  if (np.loadError) {
    setStatus('error')
    errorText.value = `读取失败：${np.loadError}（可直接书写，接口恢复后自动保存）`
    return
  }
  if (np.updatedAt) setStatus('saved', clockOf(np.updatedAt))
  else setStatus('idle')
}

/**
 * beforeunload 尽力保存：异步 axios 会被页面的销毁打断，改用 fetch keepalive。
 * 内容不限长度，超过浏览器 keepalive 上限时会抛错 → 视为「尽力而为」失败，不阻塞关闭。
 */
function onBeforeUnload() {
  if (content.value === np.lastSaved) return
  try {
    const token = localStorage.getItem(TOKEN_KEY)
    const headers = { 'Content-Type': 'application/json' }
    if (token) headers.Authorization = `Bearer ${token}`
    fetch('/api/notepad', {
      method: 'PUT',
      keepalive: true,
      headers,
      body: JSON.stringify({ content: content.value })
    }).catch(() => {})
  } catch (e) {
    /* 尽力而为，失败不打断用户 */
  }
}

onMounted(() => {
  window.addEventListener('beforeunload', onBeforeUnload)
  window.addEventListener('resize', onWinResize)
  loadWidth()
  load()
})

onBeforeUnmount(() => {
  window.removeEventListener('beforeunload', onBeforeUnload)
  window.removeEventListener('resize', onWinResize)
  window.removeEventListener('pointermove', onResizeMove)
  window.removeEventListener('pointerup', onResizeEnd)
  document.body.style.userSelect = ''
  document.body.style.cursor = ''
  // 离开列表页（进详情/录入）前把没落盘的内容补存，但别丢用户输入
  if (debounceTimer) {
    clearTimeout(debounceTimer)
    debounceTimer = null
    save()
  }
  clearTimers()
})
</script>

<style scoped>
.notepad {
  cursor: default;
  position: sticky;
  top: 80px;
  flex: 0 0 auto;
  width: 300px;
  height: calc(100vh - 100px);
  min-height: 320px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  box-sizing: border-box;
  padding: 12px 14px 14px;
  background: #fff;
  border: 1px solid #eef1f5;
  border-radius: var(--card-radius);
  box-shadow: var(--card-shadow);
}

/* 左边缘 4px 拖拽手柄（贴着面板左边框，垂直拉满） */
.np-resize {
  position: absolute;
  top: 0;
  bottom: 0;
  left: 0;
  width: 4px;
  border-radius: 2px 0 0 2px;
  cursor: col-resize;
  background: transparent;
  transition: background-color 0.15s ease;
  touch-action: none;
  z-index: 2;
}

.np-resize:hover {
  background: rgba(31, 78, 121, 0.35);
}

.np-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: nowrap;
}

.np-title {
  font-size: 19px;
  font-weight: 700;
  color: #1f2329;
  white-space: nowrap;
}

.np-status {
  flex: 1;
  min-width: 0;
  font-size: 16px;
  color: #7a8290;
  text-align: right;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.np-status.is-saving {
  color: #1f4e79;
}

.np-status.is-saved {
  color: #1a7f45;
}

.np-status.is-error {
  color: #d93026;
  font-weight: 600;
}

.np-toggle {
  width: 30px;
  height: 30px;
  flex: 0 0 30px;
  padding: 0;
  font-size: 20px;
  line-height: 1;
  color: #4e5969;
  background: #f2f4f7;
  border: 1px solid #e3e8ee;
  border-radius: 8px;
  cursor: pointer;
}

/* 导出 txt：17px（第 11 节硬性字号），禁用态明确灰掉 */
.np-export {
  flex: 0 0 auto;
  height: 30px;
  padding: 0 10px;
  font-family: inherit;
  font-size: 17px;
  line-height: 1;
  color: #fff;
  background: var(--brand);
  border: 1px solid var(--brand);
  border-radius: 8px;
  white-space: nowrap;
  cursor: pointer;
}

.np-export:hover:not(:disabled) {
  background: var(--brand-dark);
  border-color: var(--brand-dark);
}

.np-export:disabled {
  color: #a6adb8;
  background: #f2f4f7;
  border-color: #e3e8ee;
  cursor: not-allowed;
}

.np-toggle:hover {
  background: var(--brand-soft);
  color: var(--brand);
}

/* textarea 撑满可用高度，18px / 行高 1.7，不截断内容 */
/*：编辑器铺满原来的 textarea 位置 */
.np-editor-host {
  display: flex;
  flex: 1;
  min-height: 0;
}

.np-area {
  flex: 1 1 auto;
  min-height: 0;
  width: 100%;
  box-sizing: border-box;
  padding: 10px 12px;
  font-family: inherit;
  font-size: 18px;
  line-height: 1.7;
  color: #1f2329;
  background: #fcfdfe;
  border: 1px solid #e3e8ee;
  border-radius: 8px;
  resize: none;
  overflow: auto;
  outline: none;
}

.np-area:focus {
  border-color: #a3bdd5;
  background: #fff;
  box-shadow: 0 0 0 2px rgba(31, 78, 121, 0.1);
}

.np-error {
  font-size: 16px;
  line-height: 1.6;
  color: #d93026;
  background: #fff1f0;
  border: 1px solid #ffd6d3;
  border-radius: 8px;
  padding: 6px 10px;
}

/* 折叠态：36px 竖条，竖排显示「记事本」 */
.notepad-collapsed {
  position: sticky;
  top: 80px;
  flex: 0 0 36px;
  width: 36px;
  height: calc(100vh - 100px);
  min-height: 240px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  box-sizing: border-box;
  padding: 10px 0;
  background: #fff;
  border: 1px solid #eef1f5;
  border-radius: var(--card-radius);
  box-shadow: var(--card-shadow);
  cursor: pointer;
  user-select: none;
}

.notepad-collapsed:hover {
  background: var(--brand-soft);
  border-color: #c8d8e6;
}

.np-vert {
  writing-mode: vertical-rl;
  text-orientation: upright;
  font-size: 17px;
  font-weight: 700;
  letter-spacing: 3px;
  color: var(--brand);
}

.np-caret {
  font-size: 18px;
  line-height: 1;
  color: #8d95a3;
}
</style>
