<template>
  <AppLayout>
    <div class="page-wrap">
      <el-card shadow="never" class="card" body-style="padding: 16px 18px 18px">
        <!-- 顶部：标题 + 操作 -->
        <div class="bar">
          <div class="bar-left">
            <span class="page-title">事项记录</span>
            <span class="muted">记事本随手记，下方按条目梳理重点事项</span>
          </div>
          <div class="bar-right">
            <el-button :loading="npStatus === 'saving'" data-testid="flush-notepad" @click="flushNotepad">
              保存记事本
            </el-button>
          </div>
        </div>

        <!-- 顶部记事本区（与浮窗记事本同一份数据，约 6 行高，可内部滚动） -->
        <div class="np-block" data-testid="page-notepad">
          <div class="np-head">
            <span class="np-title">记事本</span>
            <span class="np-status" :class="'is-' + npStatus" data-testid="page-notepad-status">{{ npStatusText }}</span>
            <span class="np-hint">与右侧浮窗记事本同一份数据 · 打字自动保存</span>
          </div>
          <!--：记事本改用富文本编辑器（加粗 / 底色 / 分割线 / 清除格式） -->
          <NotepadEditor
            v-model="npContent"
            class="np-editor-host-page"
            :style="{ height: npHeight + 'px' }"
            placeholder="随手记点什么…（打字自动保存，不用点保存）"
            @update:model-value="onNotepadInput"
            @blur="flushNotepad"
          />
          <!-- 拖动这条把手可上下调整记事本高度；双击恢复默认 -->
          <div
            class="np-resizer"
            data-testid="notepad-resizer"
            title="拖动可调整记事本高度，双击恢复默认"
            @pointerdown="startNpResize"
            @dblclick="resetNpHeight"
          ><span class="np-resizer-grip"></span></div>
          <div v-if="npError" class="np-error">{{ npError }}</div>
        </div>

        <!-- 记事本下方：近期事项（承载本单位重点事项的增删改、归档与筛选）
             管理员不属于任何单位，后端对该模块返回 403，这里直接不渲染并给出说明 -->
        <RecentItemsPanel v-if="!auth.isAdmin" />
        <el-alert
          v-else
          class="forbidden"
          type="info"
          :closable="false"
          show-icon
          title="管理员不使用近期事项"
          description="该模块按单位隔离，管理员未绑定单位。记事本不受影响，仍可使用。"
        />
      </el-card>
    </div>
  </AppLayout>
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useNotepadStore } from '../stores/notepad.js'
import { useAuthStore } from '../stores/auth.js'
import AppLayout from '../components/AppLayout.vue'
import RecentItemsPanel from '../components/RecentItemsPanel.vue'
import NotepadEditor from '../components/NotepadEditor.vue'

/** 记事本打字防抖 800ms（与浮窗记事本一致） */
const NOTEPAD_DEBOUNCE_MS = 800

// ——— 顶部记事本区，与浮窗记事本共用 notepad store 的同一份数据 ———
const auth = useAuthStore()
const np = useNotepadStore()
const npContent = computed({
  get: () => np.content,
  set: (v) => np.setContent(v)
})
/**：记事本高度可拖动，记住上次的值，双击恢复默认 */
const NP_HEIGHT_KEY = 'duty_item_notepad_height'
const NP_HEIGHT_DEFAULT = 210
const NP_HEIGHT_MIN = 140
function readNpHeight() {
  try {
    const v = Number(localStorage.getItem(NP_HEIGHT_KEY))
    if (Number.isFinite(v) && v >= NP_HEIGHT_MIN) return v
  } catch (e) {
    /* 忽略：用默认值 */
  }
  return NP_HEIGHT_DEFAULT
}
function saveNpHeight() {
  try {
    localStorage.setItem(NP_HEIGHT_KEY, String(npHeight.value))
  } catch (e) {
    /* 忽略：只是不记忆 */
  }
}
const npHeight = ref(readNpHeight())

/** 向上拖变大、向下拖变小，范围 140px ~ 七成屏高 */
function startNpResize(e) {
  const startY = e.clientY
  const startH = npHeight.value
  const maxH = Math.round((window.innerHeight || 800) * 0.7)
  const onMove = (ev) => {
    const next = Math.round(startH + (ev.clientY - startY))
    npHeight.value = Math.min(maxH, Math.max(NP_HEIGHT_MIN, next))
  }
  const onUp = () => {
    window.removeEventListener('pointermove', onMove)
    window.removeEventListener('pointerup', onUp)
    window.removeEventListener('pointercancel', onUp)
    saveNpHeight()
  }
  window.addEventListener('pointermove', onMove)
  window.addEventListener('pointerup', onUp)
  window.addEventListener('pointercancel', onUp)
  if (e.pointerType) e.preventDefault()
}

function resetNpHeight() {
  npHeight.value = NP_HEIGHT_DEFAULT
  saveNpHeight()
}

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
    npError.value = `保存失败：${(e && e.message) || '未知错误'}（内容已留在本页，点「保存记事本」或失焦会自动重试）`
  } finally {
    npSaving = false
    if (npPending) {
      npPending = false
      saveNotepad()
    }
  }
}

/** 离开页面时把未落盘的输入补一次，避免丢字 */
function onBeforeUnload() {
  flushNotepad()
}

onMounted(() => {
  loadNotepad()
  window.addEventListener('beforeunload', onBeforeUnload)
})

onUnmounted(() => {
  window.removeEventListener('beforeunload', onBeforeUnload)
  if (npDebounce) clearTimeout(npDebounce)
})
</script>

<style scoped>
.page-wrap {
  padding: 14px 16px 24px;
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

/* 顶部记事本区（约 6 行高，超出内部滚动，不占满整屏） */
.np-block {
  margin: 14px 0 18px;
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
/*：页面记事本编辑器高度与原 textarea 相当 */
/*：高度由外层 style 决定，内部不再自己限高 */
.np-editor-host-page :deep(.np-body) {
  min-height: 0;
  max-height: none;
}

/* 拖拽把手：贴着编辑器下沿 */
.np-resizer {
  height: 14px;
  margin-top: 6px;
  display: flex;
  align-items: center;
  justify-content: center;
  cursor: row-resize;
  user-select: none;
  touch-action: none;
}

.np-resizer-grip {
  width: 54px;
  height: 4px;
  border-radius: 999px;
  background: #d6dee8;
  transition: background-color 0.15s ease;
}

.np-resizer:hover .np-resizer-grip {
  background: var(--brand, #1f4e79);
}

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
  padding: 8px 12px;
}
</style>
