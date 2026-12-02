<template>
  <AppLayout>
    <div class="page-wrap">
      <el-card shadow="never" class="card" body-style="padding: 16px 18px 8px">
        <!-- 顶部：标题 + 操作 -->
        <div class="bar">
          <div class="bar-left">
            <span class="page-title">事项记录</span>
            <span class="muted">各账号独立记录，与记事本同步</span>
          </div>
          <div class="bar-right">
            <el-button :loading="loading" @click="onRefresh">刷新</el-button>
            <!-- 增补 v2 第 35.1 节：访客只读，不显示写操作 -->
            <el-button v-if="!readOnly" type="primary" :disabled="readOnly || forbidden" data-testid="add-row" @click="onAddRow">+ 添加一行</el-button>
          </div>
        </div>

        <!-- 增补 v2 第 35.2 节：顶部记事本区（与浮窗记事本同一份数据，约 6 行高，可内部滚动） -->
        <div class="np-block" data-testid="page-notepad">
          <div class="np-head">
            <span class="np-title">记事本</span>
            <span class="np-status" :class="'is-' + npStatus" data-testid="page-notepad-status">{{ npStatusText }}</span>
            <span class="np-hint">与右侧浮窗记事本同一份数据 · 打字自动保存</span>
          </div>
          <textarea
            v-model="npContent"
            class="np-area"
            data-testid="page-notepad-area"
            spellcheck="false"
            placeholder="随手记点什么…（打字自动保存，不用点保存）"
            @input="onNotepadInput"
            @blur="flushNotepad"
          />
          <div v-if="npError" class="np-error">{{ npError }}</div>
        </div>

        <!-- 无权限：后端 code:403（读也被拒时才会出现；正常情况不再发生） -->
        <el-alert
          v-if="forbidden"
          class="forbidden"
          type="warning"
          :closable="false"
          show-icon
          title="当前账号暂时无法读取事项记录"
          description="接口返回 403，请联系管理员确认账号权限。记事本区不受影响，仍可使用。"
        />

        <!-- 保存状态行 -->
        <div class="status-line">
          <span class="save-badge" :class="'is-' + status">
            <i class="dot"></i>
            <template v-if="forbidden">当前账号无权读取事项记录</template>
            <template v-else-if="status === 'saving'">保存中…</template>
            <template v-else-if="status === 'saved'">已保存 {{ savedAt }}</template>
            <template v-else-if="status === 'error'">
              保存失败：{{ errorMsg }}
              <a class="retry" @click="onRetry">（点击重试）</a>
            </template>
            <template v-else-if="status === 'loaderror'">
              读取失败：{{ loadError }} <a class="retry" @click="load">（点击重试）</a>
            </template>
            <template v-else>数据已是最新</template>
          </span>
          <span class="muted">
            <template v-if="readOnly">· 访客账号为只读：事项记录只能查看，记事本可编辑</template>
            <template v-else>· 输入后 0.7 秒自动存盘，失焦立即存盘；直接关闭页面也会尽力保存</template>
          </span>
        </div>

        <!-- 空状态提示：表格里仍保留 1 行可编辑空行，不白屏 -->
        <div v-if="!rows.length && !loading && !forbidden && !readOnly" class="empty-hint-bar">
          还没有事项记录。直接在下面这行空白处填写即可，改动会自动保存；需要更多行点右上角「+ 添加一行」。
        </div>
        <div v-else-if="!rows.length && !loading && !forbidden && readOnly" class="empty-hint-bar">
          还没有事项记录。访客账号为只读，可查看但不能新增。
        </div>

        <el-table
          v-loading="loading"
          class="record-table"
          :data="displayRows"
          row-key="_uid"
          border
          stripe
          :row-class-name="rowClassName"
        >
          <!-- 1 序号：只读，后端生成 -->
          <el-table-column label="序号" prop="seq" :width="96" align="center">
            <template #default="{ row }">
              <span class="num">{{ row.seq }}</span>
            </template>
          </el-table-column>

          <!-- 2 日期：自由文本（11.20 / 11月25日 都行），内容走时间片段标红 -->
          <el-table-column label="日期" :width="158">
            <template #default="{ row }">
              <div class="date-cell" :class="{ idle: !!row.dateText && editingUid !== row._uid }">
                <el-input
                  v-model="row.dateText"
                  placeholder="如 11.20"
                  :disabled="readOnly || forbidden"
                  @input="onEdit(row)"
                  @focus="editingUid = row._uid"
                  @blur="onBlur(row)"
                />
                <!-- 未聚焦时用 TimeText 覆盖显示（透明掉 input 的文字），保持全站时间标红口径 -->
                <div v-if="row.dateText && editingUid !== row._uid" class="date-ghost" aria-hidden="true">
                  <TimeText :text="row.dateText" />
                </div>
              </div>
            </template>
          </el-table-column>

          <!-- 3 事项 -->
          <el-table-column label="事项" min-width="260">
            <template #default="{ row }">
              <el-input
                v-model="row.item"
                placeholder="填写事项"
                :disabled="readOnly || forbidden"
                @input="onEdit(row)"
                @blur="onBlur(row)"
              />
            </template>
          </el-table-column>

          <!-- 4 经办人 -->
          <el-table-column label="经办人" :width="184">
            <template #default="{ row }">
              <el-input
                v-model="row.handler"
                placeholder="填写经办人"
                :disabled="readOnly || forbidden"
                @input="onEdit(row)"
                @blur="onBlur(row)"
              />
            </template>
          </el-table-column>

          <!-- 5 备注（删除按钮放在本行末尾，保证表格仍是固定的 5 列） -->
          <el-table-column label="备注" min-width="420">
            <template #default="{ row }">
              <div class="note-cell">
                <el-input
                  v-model="row.note"
                  placeholder="填写备注"
                  :disabled="readOnly || forbidden"
                  @input="onEdit(row)"
                  @blur="onBlur(row)"
                />
                <el-button link type="danger" class="del-btn" :disabled="readOnly || forbidden" @click="onDelete(row)"
                  >删除</el-button
                >
              </div>
            </template>
          </el-table-column>
        </el-table>

        <div class="foot-hint">
          <span class="muted">
            共 {{ rows.length }} 行 · 列固定为「序号 / 日期 / 事项 / 经办人 / 备注」，不可增删列。删除后序号由后端自动重排。
          </span>
        </div>
      </el-card>
    </div>
  </AppLayout>
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import AppLayout from '../components/AppLayout.vue'
import TimeText from '../components/TimeText.vue'
import { itemRecordApi } from '../api/index.js'
import { useAuthStore } from '../stores/auth.js'
import { useNotepadStore } from '../stores/notepad.js'
import { TOKEN_KEY } from '../api/http.js'

/** 增补 v2 16.3：防抖 700ms 自动保存 */
const DEBOUNCE_MS = 700
/** 记事本打字防抖 800ms（与浮窗记事本一致） */
const NOTEPAD_DEBOUNCE_MS = 800

const auth = useAuthStore()
/** 增补 v2 第 35.1 节：访客只读（事项记录的增删改），记事本例外，仍可编辑 */
const readOnly = computed(() => auth.isVisitor)

// ——— 增补 v2 第 35.2 节：顶部记事本区，与浮窗记事本共用 notepad store 的同一份数据 ———
const np = useNotepadStore()
const npContent = computed({
  get: () => np.content,
  set: (v) => np.setContent(v)
})
const npStatus = ref('idle') // idle | saving | saved | error
const npError = ref('')
let npDebounce = null
let npSaving = false
let npPending = false

const npStatusText = computed(() => {
  if (npStatus.value === 'saving') return '保存中…'
  if (npStatus.value === 'error') return '保存失败'
  if (npStatus.value === 'saved') return `已保存 ${np.savedClock || nowHms()}`
  return '未输入'
})

function nowHms() {
  const d = new Date()
  const p = (n) => String(n).padStart(2, '0')
  return `${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`
}

async function loadNotepad() {
  await np.fetch(true)
  if (np.loadError) {
    npStatus.value = 'error'
    npError.value = `读取失败：${np.loadError}（可直接书写，接口恢复后自动保存）`
    return
  }
  npStatus.value = np.updatedAt ? 'saved' : 'idle'
}

function onNotepadInput() {
  npStatus.value = 'saving'
  npError.value = ''
  if (npDebounce) clearTimeout(npDebounce)
  npDebounce = setTimeout(() => {
    npDebounce = null
    saveNotepad()
  }, NOTEPAD_DEBOUNCE_MS)
}

function flushNotepad() {
  if (npDebounce) {
    clearTimeout(npDebounce)
    npDebounce = null
    saveNotepad()
  }
}

async function saveNotepad() {
  const snapshot = npContent.value
  if (snapshot === np.lastSaved) {
    if (npStatus.value === 'saving') npStatus.value = 'saved'
    return
  }
  if (npSaving) {
    npPending = true
    return
  }
  npSaving = true
  npStatus.value = 'saving'
  try {
    await np.save(snapshot)
    npStatus.value = 'saved'
    npError.value = ''
  } catch (e) {
    npStatus.value = 'error'
    npError.value = `保存失败：${(e && e.message) || '未知错误'}（内容已留在本页，点「刷新」或失焦会自动重试）`
  } finally {
    npSaving = false
    if (npPending) {
      npPending = false
      saveNotepad()
    }
  }
}

// 行对象的稳定本地 key：v-for 用它，避免 POST 转正时 id 变化导致输入框重挂丢焦点
let uidSeed = 0
const nextUid = () => `r${++uidSeed}`

const rows = ref([])
const placeholder = ref(makeRow())
const loading = ref(false)
const forbidden = ref(false)
const loadError = ref('')
const errorMsg = ref('')
const savedAt = ref('')
const hasSaved = ref(false)
const savingCount = ref(0)
const editingUid = ref('')

// 每个 row 一个防抖计时器：uid -> timeoutId
const timers = new Map()

function emptyPayload() {
  return { dateText: '', item: '', handler: '', note: '' }
}

function snapshotOf(row) {
  return {
    dateText: row.dateText || '',
    item: row.item || '',
    handler: row.handler || '',
    note: row.note || ''
  }
}

/** 后端记录 → 本地行；_saved 存最后一次成功落盘的值，用来判断脏与否 */
function hydrate(rec) {
  const row = {
    _uid: nextUid(),
    id: rec && rec.id != null ? rec.id : null,
    seq: rec && rec.seq != null ? rec.seq : 1,
    dateText: (rec && rec.dateText) || '',
    item: (rec && rec.item) || '',
    handler: (rec && rec.handler) || '',
    note: (rec && rec.note) || '',
    updatedAt: (rec && rec.updatedAt) || null
  }
  row._saved = snapshotOf(row)
  return row
}

/** 空状态用的虚拟空行：id=null，用户一旦填写就转成真实记录（POST） */
function makeRow() {
  return hydrate(null)
}

function isDirty(row) {
  if (!row) return false
  const a = snapshotOf(row)
  const b = row._saved || emptyPayload()
  return a.dateText !== b.dateText || a.item !== b.item || a.handler !== b.handler || a.note !== b.note
}

/** 空表时显示 1 行可编辑空行，不白屏 */
const displayRows = computed(() => (rows.value.length ? rows.value : [placeholder.value]))

const status = computed(() => {
  if (forbidden.value) return 'forbidden'
  if (errorMsg.value) return 'error'
  if (savingCount.value > 0) return 'saving'
  if (hasSaved.value) return 'saved'
  if (loadError.value) return 'loaderror'
  return 'idle'
})

function rowClassName({ row }) {
  return row.id == null ? 'row-placeholder' : ''
}

function hhmmss(d) {
  const p = (n) => String(n).padStart(2, '0')
  return `${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`
}

/** 后端 code:403 统一友好提示（16.1） */
function friendly(e) {
  // 增补 v2 第 35.1 节：读放开后 403 只剩「访客写操作被拒」这一种情况
  if (e && e.code === 403) return '访客账号为只读，仅可使用记事本'
  if (e && e.code === 404) return '记录不存在（可能已被删除）'
  if (e && e.code === 401) return '登录已过期，请重新登录'
  return (e && e.message) || '网络错误'
}

function clearTimer(uid) {
  const t = timers.get(uid)
  if (t) {
    clearTimeout(t)
    timers.delete(uid)
  }
}

function clearAllTimers() {
  timers.forEach((t) => clearTimeout(t))
  timers.clear()
}

// ——— 读取：进页面先 GET，渲染已有数据，绝不是每次给一张空表 ———
async function load() {
  loading.value = true
  loadError.value = ''
  try {
    const data = await itemRecordApi.list()
    rows.value = (Array.isArray(data) ? data : []).map(hydrate)
    forbidden.value = false
    errorMsg.value = ''
    if (!rows.value.length) placeholder.value = makeRow()
  } catch (e) {
    if (e && e.code === 403) {
      forbidden.value = true
      rows.value = []
    } else {
      // 读取失败时保留用户已经看到的内容，不清空
      loadError.value = friendly(e)
    }
  } finally {
    loading.value = false
  }
}

async function onRefresh() {
  // 先把手上的改动存掉，避免刷新把未保存输入盖掉
  flushNotepad()
  await flushAll()
  await load()
}

// ——— 编辑 → 防抖 700ms 自动保存 ———
function onEdit(row) {
  if (forbidden.value || readOnly.value) return
  errorMsg.value = ''
  clearTimer(row._uid)
  timers.set(
    row._uid,
    setTimeout(() => {
      timers.delete(row._uid)
      saveRow(row)
    }, DEBOUNCE_MS)
  )
}

/** 失焦立即保存 */
function onBlur(row) {
  editingUid.value = ''
  clearTimer(row._uid)
  saveRow(row)
}

/**
 * 单行保存：没有 id 的先 POST（空状态那行），有 id 的 PUT。
 * 失败绝不动 row 里的内容 —— 用户输入原样保留，只改状态提示。
 */
async function saveRow(row) {
  if (!row || forbidden.value || readOnly.value) return
  if (row._saving) {
    row._again = true
    return
  }
  if (!isDirty(row)) return

  const payload = snapshotOf(row)
  row._saving = true
  savingCount.value += 1
  try {
    let res
    if (row.id == null) {
      res = await itemRecordApi.create(payload)
      row.id = res && res.id != null ? res.id : null
      row.seq = res && res.seq != null ? res.seq : row.seq
      row.updatedAt = (res && res.updatedAt) || null
      // 空状态那行转正，进入真实列表（同一个对象，v-for key 稳定，输入框不失焦）
      if (row.id != null && !rows.value.includes(row)) rows.value.push(row)
    } else {
      res = await itemRecordApi.update(row.id, payload)
      row.updatedAt = (res && res.updatedAt) || row.updatedAt
    }
    row._saved = payload
    errorMsg.value = ''
    savedAt.value = hhmmss(new Date())
    hasSaved.value = true
  } catch (e) {
    errorMsg.value = friendly(e)
    if (e && e.code === 403) forbidden.value = true
  } finally {
    row._saving = false
    savingCount.value = Math.max(0, savingCount.value - 1)
    if (row._again) {
      row._again = false
      saveRow(row)
    }
  }
}

function onRetry() {
  errorMsg.value = ''
  flushAll()
}

async function flushAll() {
  clearAllTimers()
  const all = rows.value.slice()
  if (!rows.value.length && placeholder.value) all.push(placeholder.value)
  const dirty = all.filter(isDirty)
  await Promise.all(dirty.map((r) => saveRow(r)))
}

// ——— 新增 / 删除 ———
async function onAddRow() {
  if (forbidden.value || readOnly.value) return
  // 空状态那行如果填过东西，先存成正记录，否则会丢
  if (!rows.value.length && placeholder.value && isDirty(placeholder.value)) {
    await saveRow(placeholder.value)
  }
  try {
    const res = await itemRecordApi.create({})
    rows.value.push(hydrate(res))
    errorMsg.value = ''
    ElMessage.success(`已新增第 ${res && res.seq != null ? res.seq : rows.value.length} 行`)
  } catch (e) {
    if (e && e.code === 403) forbidden.value = true
    errorMsg.value = ''
    ElMessage.error(friendly(e))
  }
}

async function onDelete(row) {
  if (forbidden.value || readOnly.value) return

  // 还没落盘的空状态行：直接本地清掉
  if (row.id == null) {
    clearTimer(row._uid)
    placeholder.value = makeRow()
    return
  }

  try {
    await ElMessageBox.confirm(
      `确定删除第 ${row.seq} 行（${row.item || '空行'}）吗？删除后序号会由后端自动重排。`,
      '删除确认',
      { type: 'warning', confirmButtonText: '确定删除', cancelButtonText: '取消' }
    )
  } catch (e) {
    return // 用户取消
  }

  clearTimer(row._uid)
  try {
    await itemRecordApi.remove(row.id)
    await load() // 序号由后端重排 → 重新拉取
    ElMessage.success('已删除')
  } catch (e) {
    // 后端 DELETE 在记录已删掉时也会回 404：以重新拉取的结果为准
    const before = rows.value.length
    await load()
    if (!rows.value.some((r) => r.id === row.id) && rows.value.length === before - 1) {
      ElMessage.success('已删除')
      return
    }
    ElMessage.error(friendly(e))
  }
}

// ——— 离开页面 / 关闭页签：尽力保存 ———
function flushSyncOnUnload() {
  // 记事本：与浮窗同一条链路，用 fetch keepalive 尽力存
  if (np.content !== np.lastSaved) {
    try {
      const token = localStorage.getItem(TOKEN_KEY)
      const headers = { 'Content-Type': 'application/json' }
      if (token) headers.Authorization = `Bearer ${token}`
      fetch('/api/notepad', {
        method: 'PUT',
        keepalive: true,
        headers,
        body: JSON.stringify({ content: np.content })
      }).catch(() => {})
    } catch (e) {
      /* 尽力而为 */
    }
  }
  const all = rows.value.slice()
  if (!rows.value.length && placeholder.value) all.push(placeholder.value)
  const dirty = all.filter(isDirty)

  dirty.forEach((row) => {
    try {
      const xhr = new XMLHttpRequest()
      if (row.id == null) {
        xhr.open('POST', '/api/item-records', false) // 同步：页面正在卸载，只能赌这一下
      } else {
        xhr.open('PUT', `/api/item-records/${row.id}`, false)
      }
      xhr.setRequestHeader('Content-Type', 'application/json')
      const token = localStorage.getItem(TOKEN_KEY)
      if (token) xhr.setRequestHeader('Authorization', `Bearer ${token}`)
      xhr.send(JSON.stringify(snapshotOf(row)))
    } catch (e) {
      /* 尽力保存，失败就算了 */
    }
  })
}

onMounted(() => {
  load()
  loadNotepad()
  window.addEventListener('beforeunload', flushSyncOnUnload)
})

onUnmounted(() => {
  window.removeEventListener('beforeunload', flushSyncOnUnload)
  clearAllTimers()
  // 离开本页前把没落盘的记事本内容补存（与浮窗记事本同一份数据）
  flushNotepad()
})

onBeforeRouteLeave(async () => {
  clearAllTimers()
  await flushAll()
  // 记事本：把挂起的防抖立刻发出去并等它落地，保证切到通知列表时浮窗看到同一份内容
  if (npDebounce) {
    clearTimeout(npDebounce)
    npDebounce = null
  }
  await saveNotepad()
  return true
})
</script>

<style scoped>
.page-wrap {
  max-width: none;
}

.card {
  border-radius: 10px;
}

/* 顶部工具栏 */
.bar {
  display: flex;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;
  padding-bottom: 12px;
  border-bottom: 1px solid #eef1f5;
}

.bar-left {
  display: flex;
  align-items: baseline;
  gap: 12px;
  flex-wrap: wrap;
  min-width: 0;
}

.bar-right {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-left: auto;
}

.forbidden {
  margin-top: 14px;
}

/* 增补 v2 第 35.2 节：顶部记事本区（约 6 行高，超出内部滚动，不占满整屏） */
.np-block {
  margin: 14px 0 4px;
  padding: 12px 14px 14px;
  border: 1px solid #e3e8ee;
  border-radius: 10px;
  background: #fcfdfe;
}

.np-head {
  display: flex;
  align-items: baseline;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 8px;
}

.np-title {
  font-size: 19px;
  font-weight: 700;
  color: #1f2329;
}

.np-status {
  font-size: 16px;
  color: #7a8290;
  font-variant-numeric: tabular-nums;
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

.np-hint {
  margin-left: auto;
  font-size: 16px;
  color: #8d95a3;
}

/* 6 行 × 18px × 1.7 ≈ 184px，再留上下内边距；超出内部滚动 */
.np-area {
  display: block;
  width: 100%;
  box-sizing: border-box;
  height: 190px;
  padding: 8px 12px;
  font-family: inherit;
  font-size: 18px;
  line-height: 1.7;
  color: #1f2329;
  background: #fff;
  border: 1px solid #e3e8ee;
  border-radius: 8px;
  resize: vertical;
  overflow: auto;
  outline: none;
}

.np-area:focus {
  border-color: #a3bdd5;
  box-shadow: 0 0 0 2px rgba(31, 78, 121, 0.1);
}

.np-error {
  margin-top: 8px;
  font-size: 16px;
  line-height: 1.6;
  color: #d93026;
  background: #fff1f0;
  border: 1px solid #ffd6d3;
  border-radius: 8px;
  padding: 6px 10px;
}

/* 保存状态行 */
.status-line {
  padding: 12px 2px 10px;
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
  font-size: 16px;
}

.save-badge {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 19px;
  font-weight: 600;
  line-height: 1.6;
  padding: 2px 14px;
  border-radius: 999px;
  border: 1px solid #d7e0ea;
  background: #eef2f7;
  color: #4a6b8a;
  white-space: nowrap;
}

.save-badge .dot {
  width: 9px;
  height: 9px;
  border-radius: 50%;
  background: currentColor;
  flex: none;
}

.save-badge.is-idle {
  background: #eef2f7;
  border-color: #d7e0ea;
  color: #4a6b8a;
}

.save-badge.is-saving {
  background: #fff3e6;
  border-color: #ffd8a8;
  color: #c25e00;
}

.save-badge.is-saved {
  background: #e7f7ed;
  border-color: #b7e3c7;
  color: #1a7f45;
}

.save-badge.is-error,
.save-badge.is-loaderror,
.save-badge.is-forbidden {
  background: #fff1f0;
  border-color: #f5c2bd;
  color: #d93026;
}

.save-badge .retry {
  color: inherit;
  font-weight: 700;
  text-decoration: underline;
  cursor: pointer;
  margin-left: 4px;
}

.save-badge .retry:hover {
  opacity: 0.8;
}

/* 空状态提示条 */
.empty-hint-bar {
  margin: 0 0 12px;
  padding: 10px 14px;
  border-radius: 8px;
  background: var(--brand-soft);
  border: 1px solid #c8d8e6;
  color: #1f4e79;
  font-size: 16px;
  line-height: 1.75;
}

/* 表格 */
.record-table {
  width: 100%;
}

.record-table :deep(.el-table__cell) {
  padding: 10px 0;
}

.record-table :deep(.el-input__inner) {
  font-size: 19px;
}

/* 序号：等宽数字 */
.num {
  font-size: 19px;
  font-weight: 700;
  color: #1f2329;
  font-variant-numeric: tabular-nums;
}

/* 日期列：未聚焦时用 TimeText 覆盖显示（红字标时间），点击即回到 input 编辑 */
.date-cell {
  position: relative;
}

.date-cell.idle :deep(.el-input__inner) {
  color: transparent;
  -webkit-text-fill-color: transparent;
}

.date-ghost {
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  display: flex;
  align-items: center;
  padding: 0 13px;
  font-size: 19px;
  line-height: 1.6;
  pointer-events: none; /* 让点击穿透到下面的 input，一次点击就能编辑 */
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

/* 备注单元格：输入框 + 行尾删除按钮（保证表格仍是固定 5 列） */
.note-cell {
  display: flex;
  align-items: center;
  gap: 10px;
}

.note-cell :deep(.el-input) {
  flex: 1 1 auto;
  min-width: 0;
}

.del-btn {
  flex: none;
  font-size: 19px;
  font-weight: 600;
  padding: 0 4px;
}

/* 空状态那行：淡黄底提示这是待填写的新行 */
.record-table :deep(.row-placeholder) > td.el-table__cell {
  background: #fffdf5;
}

/* 底部说明 */
.foot-hint {
  padding: 12px 2px 4px;
}
</style>
