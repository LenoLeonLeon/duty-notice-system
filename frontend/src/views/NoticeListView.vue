<template>
  <AppLayout>
    <!-- 左：表格主体；右：记事本（窄屏自动收成 36px 竖条，见 NotepadPanel） -->
    <div class="page-wrap page-wrap--list">
      <el-card shadow="never" class="card" :body-style="cardBodyStyle">
        <!-- 顶部：Tab + 筛选 + 操作 -->
        <div class="bar">
          <div class="tabs">
            <a
              v-for="t in TABS"
              :key="t.value"
              :class="['tab', { on: tab === t.value }]"
              @click="changeTab(t.value)"
              >{{ t.label }}</a
            >
          </div>

          <div v-if="tab !== 'routine'" class="filters" data-testid="list-toolbar">
            <el-checkbox-group v-model="workTypes" class="wt" @change="onFilterChange">
              <el-checkbox value="LONG">长期</el-checkbox>
              <el-checkbox value="SHORT">短期</el-checkbox>
            </el-checkbox-group>

            <el-radio-group v-model="view" @change="onFilterChange">
              <el-radio-button value="simple">简略</el-radio-button>
              <el-radio-button value="full">详细</el-radio-button>
            </el-radio-group>

            <el-input
              v-model="keyword"
              placeholder="搜索标题 / 正文 / 备注"
              clearable
              class="search"
              @keyup.enter="onFilterChange"
              @clear="onFilterChange"
            />

            <el-button :loading="loading" @click="onFilterChange">刷新</el-button>
            <!-- 增补 v2 第 18.3 节：回收站入口（仅 HQ/ADMIN） -->
            <el-button v-if="auth.canManageNotices" @click="goRecycle">回收站</el-button>
            <!-- 增补 v2 第 22.5 节：值班日记导出（仅中心级 HQ，契约 22.5） -->
            <el-button v-if="auth.isHq" :loading="diaryExporting" @click="onExportDiary">导出值班日记</el-button>
            <!-- 增补 v2 第 25.7 节：部门/技术组也能录入（保存为 PRIVATE，仅自己可见） -->
            <el-button v-if="auth.canCreateNotice" type="primary" @click="goNew">+ 录入通知</el-button>
          </div>
        </div>

        <div v-if="tab !== 'routine'" class="status-line">
          <span class="total">共 {{ total }} 条</span>
          <span class="sort-hint" :title="sortHintTitle">{{ sortHintText }}</span>
          <span v-if="lastUpdated" class="muted">· 更新于 {{ lastUpdated }}</span>
          <!-- 增补 v2 第 34.5 节：轮询间隔按作息动态显示（15 秒 / 60 秒 / 夜间静默） -->
          <span class="muted" data-testid="poll-text">· {{ pollText }}</span>
          <span v-if="silentError" class="warn">· 自动刷新失败：{{ silentError }}</span>
        </div>

        <!-- 增补 v2 第 19.1/19.2 节：勾选数 > 0 时出现的批量操作条 -->
        <div v-if="selectedCount > 0" class="batch-bar" data-testid="batch-bar">
          <span class="batch-count">已选 <b>{{ selectedCount }}</b> 条</span>

          <a
            v-if="canSelectAllAcrossPages"
            class="batch-link"
            :class="{ disabled: crossLoading }"
            data-testid="select-all-across"
            @click="selectAllAcrossPages"
            >{{ crossLoading ? '正在取全部 id…' : `选择全部 ${total} 条` }}</a
          >

          <template v-if="auth.canManageNotices">
            <el-button type="success" :loading="batchBusy === 'complete'" :disabled="batchDisabled" @click="runBatch('complete')"
              >批量完成</el-button
            >
            <el-button type="warning" plain :loading="batchBusy === 'uncomplete'" :disabled="batchDisabled" @click="runBatch('uncomplete')"
              >批量撤回完成</el-button
            >
            <el-button type="primary" plain :loading="batchBusy === 'remind'" :disabled="batchDisabled" @click="runBatch('remind')"
              >批量提醒下级</el-button
            >
            <el-button type="danger" :loading="batchBusy === 'delete'" :disabled="batchDisabled" @click="runBatch('delete')"
              >批量删除</el-button
            >
          </template>

          <template v-else-if="auth.isUnit">
            <el-button type="primary" :loading="batchBusy === 'accept'" :disabled="batchDisabled" @click="runBatch('accept')"
              >批量受理</el-button
            >
            <el-button type="success" :loading="batchBusy === 'unit-complete'" :disabled="batchDisabled" @click="runBatch('unit-complete')"
              >批量完成本单位</el-button
            >
            <el-button
              type="warning"
              plain
              :loading="batchBusy === 'unit-uncomplete'"
              :disabled="batchDisabled"
              @click="runBatch('unit-uncomplete')"
              >批量撤回本单位完成</el-button
            >
          </template>

          <el-button link type="info" data-testid="clear-selection" @click="clearSelection()">取消选择</el-button>

          <span v-if="overBatchLimit" class="batch-over">单次最多 {{ BATCH_MAX }} 条，当前已选 {{ selectedCount }} 条，请分批处理</span>
        </div>

        <!-- 增补 v2 第 32.3 节：「经常性工作」Tab 内是列表（不是通知表格），单独组件承载 -->
        <RoutineTaskPanel v-if="tab === 'routine'" />

        <el-table
          v-else
          ref="tableRef"
          v-loading="loading"
          :data="displayItems"
          :class="['notice-table', view === 'full' ? 'is-full' : 'is-simple']"
          row-key="id"
          border
          stripe
          :row-class-name="rowClassName"
          @header-dragend="onHeaderDragend"
          @select="onSelect"
          @select-all="onSelectAll"
        >
          <!-- 增补 v2 第 19.1 节：勾选列（48px），表头 checkbox = 当前页全选/全不选 -->
          <el-table-column type="selection" width="48" :resizable="false" class-name="col-sel" label-class-name="col-sel" />
          <template #empty>
            <div class="empty-state">
              <svg class="empty-icon" viewBox="0 0 64 64" fill="none" aria-hidden="true">
                <rect x="9" y="14" width="46" height="38" rx="5" stroke="currentColor" stroke-width="2.6" />
                <path d="M9 25h46" stroke="currentColor" stroke-width="2.6" />
                <path d="M18 33h12M18 41h20" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" />
                <circle cx="45" cy="33" r="3" fill="currentColor" />
              </svg>
              <div class="empty-text">暂无通知</div>
              <div class="empty-hint">
                {{ keyword ? '换个关键词试试，或清空搜索条件' : '当前分类下没有记录，切换「全部」查看或点右上角「+ 录入通知」' }}
              </div>
            </div>
          </template>

          <el-table-column label="序号" prop="seq" :width="colW.seq" align="center">
            <template #default="{ row }">
              <span class="num">{{ row.seq }}</span>
            </template>
          </el-table-column>

          <el-table-column label="标题" prop="title" :width="colW.title">
            <template #default="{ row }">
              <div class="title-line">
                <span v-if="row.pinned" class="tag-pin" title="已置顶：本账号置顶的通知排在最前">置顶</span>
                <!-- 增补 v2 第 32.4 节：备注触发后除写备注者外都显示「有改动」，打开详情即清 -->
                <span v-if="showChanged(row)" class="tag-changed" data-testid="tag-changed" title="有备注改动，打开详情后该标记自动清除">有改动</span>
                <span class="title-text">{{ row.title }}</span>
              </div>
              <div class="tag-line">
                <span v-if="row.complete" class="tag-done">已完成</span>
                <span :class="row.workType === 'LONG' ? 'tag-long' : 'tag-short'">{{ workTypeText(row.workType) }}</span>
                <span class="tag-run">{{ row.category || '未分类' }}</span>
                <span v-if="row.workTypeChanged" class="tag-overdue">归类已变化</span>
              </div>
            </template>
          </el-table-column>

          <!-- 详细模式：通知内容列＝全表最宽列（占主体），最多 6 行，悬浮看全文 -->
          <el-table-column
            v-if="view === 'full'"
            label="通知内容"
            prop="content"
            :width="colW.content"
            class-name="cell-content"
          >
            <template #default="{ row }">
              <el-tooltip placement="top-start" :show-after="200" popper-class="content-tooltip" :enterable="true">
                <template #content>
                  <div class="ph">全文（共 {{ (row.content || '').length }} 字）</div>
                  <div class="pre-wrap tip"><TimeText :text="row.content || '（无正文）'" /></div>
                </template>
                <div class="content-snippet"><TimeText :text="row.content || '（无正文）'" /></div>
              </el-tooltip>
            </template>
          </el-table-column>

          <!-- 增补 v2 第 27.4 节：备注＝原 note ＋ 各账号 remarks，逐行显示、不截断 -->
          <el-table-column label="备注" :width="colW.note" class-name="cell-note">
            <template #default="{ row }">
              <div class="note-cell">
                <div
                  v-for="(line, li) in remarkLines(row)"
                  :key="li"
                  :class="['note-clamp', { 'note-origin': line.isNote }]"
                  :title="line.text"
                >
                  <TimeText :text="line.text" />
                </div>
                <span v-if="!remarkLines(row).length" class="muted">—</span>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="时间节点" prop="node" :width="colW.node" class-name="cell-node">
            <template #header>
              <span class="th-sort" :class="{ 'is-default': sortState === 'default' }" :title="sortHintTitle" @click="toggleNodeSort">
                时间节点
                <span class="arrows" :class="{ neutral: sortState === 'default' }">
                  <svg class="arw" :class="{ on: sortState === 'asc' }" width="11" height="7" viewBox="0 0 10 7" aria-hidden="true">
                    <path d="M5 0 10 7H0z" fill="currentColor" />
                  </svg>
                  <svg class="arw" :class="{ on: sortState === 'desc' }" width="11" height="7" viewBox="0 0 10 7" aria-hidden="true">
                    <path d="M5 7 0 0h10z" fill="currentColor" />
                  </svg>
                </span>
                <span v-if="sortState === 'default' && view === 'simple'" class="sort-default">默认</span>
              </span>
            </template>
            <!-- 增补 v2 第 18.1 节：该通知的全部节点逐行列出（不再用「共 N 个节点」角标概括），
                 每个节点按后端 nodes[].nodeRedFlag 独立标红 -->
            <template #default="{ row }">
              <div v-if="rowNodes(row).length" class="nodes">
                <div v-for="n in rowNodes(row)" :key="n.id" class="node-row">
                  <div class="node-line">
                    <span class="node-mark" :class="{ done: n.done }">{{ n.done ? '☑' : '☐' }}</span>
                    <span :class="[isNodeRed(n, row) ? 'node-flag' : 'node-time', view === 'full' ? 'node-two' : '']">
                      <template v-if="view === 'full'">
                        <span class="nl">{{ formatDate(n.nodeTime) }}</span>
                        <span class="nl">{{ formatTime(n.nodeTime) }}</span>
                      </template>
                      <template v-else>{{ formatDateTime(n.nodeTime) }}</template>
                    </span>
                  </div>
                  <div v-if="n.label" class="nl-lb" :title="n.label">{{ n.label }}</div>
                </div>
              </div>
              <div v-else class="node-time muted">无节点</div>
              <div v-if="row.overdue" class="node-meta">
                <span class="tag-overdue">已逾期</span>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="录入时间" prop="createdAt" :width="colW.created">
            <template #default="{ row }">
              <template v-if="view === 'full'">
                <div class="created-line num" :title="formatDateTime(row.createdAt)">{{ formatDate(row.createdAt) }}</div>
                <div class="created-line num">{{ formatTime(row.createdAt) }}</div>
              </template>
              <span v-else class="muted num">{{ formatDateTime(row.createdAt) }}</span>
            </template>
          </el-table-column>


          <!-- 无内容填充列（min-width 吸收剩余宽度）：把别的列拖窄时右端不会断裂 -->
          <el-table-column prop="__fill__" label="" :min-width="FILL_MIN" align="center" :resizable="false" class-name="col-fill" label-class-name="col-fill" />

          <el-table-column label="操作" prop="ops" :width="colW.ops" fixed="right">
            <template #default="{ row }">
              <div class="ops" data-testid="row-ops">
                <el-button class="op-btn" type="primary" plain @click="goDetail(row)">详情</el-button>

                <template v-if="tab !== 'done'">
                  <template v-if="auth.canManageNotices">
                    <el-button class="op-btn" type="success" :loading="busyId === row.id" @click="doComplete(row)">已完成</el-button>
                  </template>
                  <template v-else-if="auth.isUnit">
                    <el-button
                      v-if="canAccept(row)"
                      class="op-btn"
                      type="primary"
                      :loading="busyId === row.id"
                      @click="doAccept(row)"
                      >受理</el-button
                    >
                    <el-button
                      v-else-if="canUnitComplete(row)"
                      class="op-btn"
                      type="success"
                      :loading="busyId === row.id"
                      @click="doUnitComplete(row)"
                      >完成</el-button
                    >
                    <span v-else class="muted small">本单位{{ myStatusText(row) }}</span>
                  </template>
                </template>

                <template v-else>
                  <el-button
                    v-if="auth.canManageNotices"
                    class="op-btn"
                    type="warning"
                    plain
                    :loading="busyId === row.id"
                    @click="doUncomplete(row)"
                    >撤回完成</el-button
                  >
                  <el-button
                    v-else-if="auth.isUnit && myStatus(row) === 'DONE'"
                    class="op-btn"
                    type="warning"
                    plain
                    :loading="busyId === row.id"
                    @click="doUnitUncomplete(row)"
                    >撤回完成</el-button
                  >
                </template>
              </div>
              <div v-if="auth.canManageNotices && row.unitSummary" class="unit-summary">{{ row.unitSummary }}</div>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="tab !== 'routine'" class="pager">
          <el-pagination
            v-model:current-page="page"
            v-model:page-size="size"
            :total="total"
            :page-sizes="[20, 50, 100]"
            layout="total, sizes, prev, pager, next, jumper"
            background
            @current-change="onPageChange"
            @size-change="onSizeChange"
          />
        </div>
      </el-card>

      <NotepadPanel />
    </div>

    <!-- §50.3 右下角固定悬浮「+ 录入通知」：仅 auth.canCreateNotice 时出现，悬停展开文字 -->
    <button
      v-if="auth.canCreateNotice"
      type="button"
      class="fab-create"
      title="录入通知"
      data-testid="notice-fab-create"
      :style="FAB_STYLE"
      @click="goNew"
    >
      <span class="fab-plus">+</span>
      <span class="fab-label">录入通知</span>
    </button>
  </AppLayout>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import AppLayout from '../components/AppLayout.vue'
import NotepadPanel from '../components/NotepadPanel.vue'
import RoutineTaskPanel from '../components/RoutineTaskPanel.vue'
import TimeText from '../components/TimeText.vue'
import { noticeApi, diaryApi } from '../api/index.js'
import { useAuthStore } from '../stores/auth.js'
import { useNoticeListStore } from '../stores/noticeList.js'
import { formatDate, formatDateTime, formatTime, nowClock } from '../utils/time.js'
import { isNodeRed } from '../utils/nodeRed.js'
import { createAdaptivePoller, pollIntervalMs, pollIntervalText } from '../utils/pollSchedule.js'

const TABS = [
  { label: '全部', value: 'all' },
  { label: '今日', value: 'today' },
  { label: '前期', value: 'earlier' },
  // 增补 v2 第 32.3 节：顺序固定为 全部 | 今日 | 前期 | 经常性工作 | 已完成
  { label: '经常性工作', value: 'routine' },
  { label: '已完成', value: 'done' }
]

const auth = useAuthStore()

/* ————— §50.3 右下角悬浮「+ 录入通知」 ————— */
/** fixed 右下 32px（写进内联样式，便于核对计算样式） */
const FAB_STYLE = { position: 'fixed', right: '32px', bottom: '32px' }
/** 有悬浮按钮时列表底部留 72px 内边距，避免遮挡分页条与最后一行 */
const cardBodyStyle = computed(() =>
  auth.canCreateNotice ? 'padding: 16px 12px 72px' : 'padding: 16px 12px 8px'
)
const route = useRoute()
const router = useRouter()
const listStore = useNoticeListStore()

/** 末端无内容填充列的 min-width：吸收剩余宽度，用户把别的列拖窄时右端不会断裂 */
const FILL_MIN = 1

// 列表「观看位置」：初值取自 store —— 从详情/编辑页返回时恢复，F5 后 store 重建即回默认
const tab = ref(listStore.tab)
const workTypes = ref([...listStore.workTypes])
const view = ref(listStore.view)
const sort = ref(listStore.sort)
const order = ref(listStore.order)
const keyword = ref(listStore.keyword)
const page = ref(listStore.page)
const size = ref(listStore.size)

const tableWidth = ref(1296)
const items = ref([])
const total = ref(0)
const loading = ref(false)
const silentError = ref('')
const lastUpdated = ref('')
const busyId = ref(null)
const focusId = ref(null)
const tableRef = ref(null)

/* ——— 增补 v2 第 19 节：多选 / 全选 / 批量处理 ———
 * pickedIds 是选择的唯一真源（id 数组）；表格自带的勾选态只是它的镜像，
 * 因此轮询刷新换了行对象后，勾选状态仍然保持一致（不会「已选 N 条」但框是空的）。 */
const pickedIds = ref([])
const crossAll = ref(false) // true = 已「选择全部 N 条」（跨页）
const crossLoading = ref(false)
const batchBusy = ref('') // '' | 'complete' | 'delete' | ...
const BATCH_MAX = 200 // 契约 19.3：单次批量上限 200 条
let selectionSyncLock = false // 程序化改勾选时置位，避免 select/select-all 回写成用户操作
/* 换数据（刷新/轮询/翻页）期间置位：Element Plus 在 data 变化时会清空自身勾选并派发事件，
 * 那不是用户操作，绝不能因此把 pickedIds 清空（否则 30 秒轮询一次就把已选弄丢）。 */
let dataReplacing = false

const selectedCount = computed(() => pickedIds.value.length)
const overBatchLimit = computed(() => selectedCount.value > BATCH_MAX)
const batchDisabled = computed(() => !!batchBusy.value || overBatchLimit.value)

/** 勾选数 == 当前页条数 且 total > 当前页条数 → 出现「选择全部 N 条」 */
const canSelectAllAcrossPages = computed(
  () => !crossAll.value && displayItems.value.length > 0 && selectedCount.value === displayItems.value.length && total.value > displayItems.value.length
)

/** 已选中「含 ≥2 个时间节点」的条数（仅当前页可知，跨页全选时按当前页统计并另行说明） */
const multiNodeCount = computed(() => {
  const set = new Set(pickedIds.value.map(Number))
  return (items.value || []).filter((r) => set.has(Number(r.id)) && Number(r.nodeCount || 0) >= 2).length
})

const BATCH_LABELS = {
  complete: '批量完成',
  uncomplete: '批量撤回完成',
  remind: '批量提醒下级',
  delete: '批量删除',
  accept: '批量受理',
  'unit-complete': '批量完成本单位',
  'unit-uncomplete': '批量撤回本单位完成'
}

/**
 * 增补 v2 第 34.5 节：轮询间隔按作息动态取值（工作时间 15 秒 / 休息时间 60 秒 / 01:00–07:00 停止）。
 * 每 60 秒一次的「调度检查」会重算间隔并重建数据定时器，所以 11:59 → 12:00 这种跨时段切换
 * 不需要刷新页面。静默期不发请求，但手动「刷新」与切回前台照拉（见 refreshNow / onVisibilityChange）。
 */
const pollText = ref(pollIntervalText(pollIntervalMs(new Date())))
const poller = createAdaptivePoller({
  run: () => {
    if (loading.value) return
    load({ silent: true })
  },
  isPaused: () => document.visibilityState !== 'visible',
  onIntervalChange: (ms) => {
    pollText.value = pollIntervalText(ms)
  }
})
let focusHandled = false

/**
 * 本页所有一次性定时器都登记在这里，卸载时统一 clear（增补 v2 第 32.1 节：不许泄漏）。
 * 两个来源：焦点高亮的 3.6 秒复位、恢复滚动位置的逐帧重试。
 */
const pendingTimers = new Set()
function later(fn, ms) {
  const id = setTimeout(() => {
    pendingTimers.delete(id)
    fn()
  }, ms)
  pendingTimers.add(id)
  return id
}
function clearPendingTimers() {
  pendingTimers.forEach((id) => clearTimeout(id))
  pendingTimers.clear()
}

/** highlight=true 的整行置顶（其余保持服务端顺序） */
const displayItems = computed(() => {
  const arr = items.value || []
  const hi = arr.filter((r) => r.highlight)
  if (!hi.length) return arr
  return [...hi, ...arr.filter((r) => !r.highlight)]
})

function workTypeText(t) {
  return t === 'LONG' ? '长期' : t === 'SHORT' ? '短期' : (t || '—')
}

/**
 * 增补 v2 第 27.4 节：备注列＝原 note（第一条）＋各账号 remarks 各占一行 `组织：内容`。
 * 兜底：remarks 缺失/非数组/元素字段缺失都不报错；全空返回 [] 由模板显示「—」。
 */
function remarkLines(row) {
  const out = []
  const note = String(row?.note || '').trim()
  if (note) out.push({ text: note, isNote: true })
  const remarks = Array.isArray(row?.remarks) ? row.remarks : []
  remarks.forEach((r) => {
    if (!r || typeof r !== 'object') return
    const content = String(r.content ?? '').trim()
    if (!content) return
    const org = String(r.orgName || r.displayName || '').trim()
    out.push({ text: org ? `${org}：${content}` : content, isNote: false })
  })
  return out
}

/** 该行要逐行列出的全部节点（后端顺序即显示顺序） */
function rowNodes(row) {
  return Array.isArray(row?.nodes) ? row.nodes : []
}


/**
 * 「时间节点」列头三态循环：节点升序 → 节点降序 → 默认（录入时间倒序）。
 * 图标/文案全部由 sortState 派生，保证「显示」与「实际请求参数」永远一致。
 */
const SORT_CYCLE = [
  { sort: 'nodeTime', order: 'asc' },
  { sort: 'nodeTime', order: 'desc' },
  { sort: 'createdAt', order: 'desc' }
]

const sortState = computed(() => {
  if (sort.value === 'nodeTime') return order.value === 'asc' ? 'asc' : 'desc'
  return 'default'
})

const sortHintText = computed(() =>
  sortState.value === 'asc' ? '排序：时间节点 升序' : sortState.value === 'desc' ? '排序：时间节点 降序' : '排序：录入时间 倒序（默认）'
)

const sortHintTitle = computed(
  () =>
    `当前：${sortHintText.value.replace('排序：', '')}；点击列头循环切换 节点升序 → 节点降序 → 录入时间（默认）`
)

/**
 * 列宽全部是**显式 width**（不是 min-width），Element Plus 才会给每一列出拖拽把手。
 * 合计 == 容器宽度 → 默认态 scrollWidth === clientWidth（1366×768 不出横向滚动条）。
 * 用户拖过的列宽（listStore.colOverrides）优先于默认值，且只在本次会话内有效。
 */
const COL_KEY_BY_LABEL = {
  序号: 'seq',
  标题: 'title',
  通知内容: 'content',
  备注: 'note',
  时间节点: 'node',
  录入时间: 'created',
  操作: 'ops'
}

const colW = computed(() => {
  const fallback =
    typeof window !== 'undefined' && window.innerWidth ? window.innerWidth - 110 : 1256
  const avail = Math.max(900, tableWidth.value || fallback)
  let base
  if (view.value === 'full') {
    /*
     * 详细模式（v3 任务 2 的硬约束）：
     *   · 「通知内容」＝全表最宽列，吃掉其余全部宽度，1366 下 ≥40% 表宽；
     *   · 所有列都是显式 width，合计 ≤ 容器宽度，因此 1366×768 不会出现横向滚动条。
     * 固定列取值依据（19px 表头/正文实测）：
     *   序号 66（「序号」两字不竖排）、录入时间 114（日期/时刻两行，16px 日期 91px + 内边距）、
     *   操作 250（88px + 8px + 91px 按钮 + 单元格内边距）、
     *   时间节点 170（增补 v2 第 18.1 节：逐行列出全部节点，需容纳「☐ + 19px 日期 106px」+ 内边距）。
     */
    const SEQ = 66          // 表头「序号」19px(38px) + 24px 内边距 + 余量，不出现省略号
    const CREATED = 114     // 录入时间拆两行（16px 日期 91px + 内边距）
    const OPS = 236         // 两枚按钮并排：88 + 8 + 91 + 单元格内边距
    const NODE = 170        // 多节点逐行列出：勾选态 + 19px 日期 106px + 内边距
    /* 增补 v2 第 19.1 节：最左勾选列 48px。合计仍 == 容器宽度（它进 FIXED 参与折算），
       所以 1366×768 依旧不出横向滚动条。 */
    const SEL = 48          // type="selection" 勾选列
    const FIXED = SEQ + CREATED + OPS + NODE + SEL
    /*
     * v4 修正：原来内容列吃 40%、标题只剩 110px（约 5 字/行、折 3~4 行）、备注只剩 78px
     * （被截成「行驶…」，备注里标红的时间看不见）。现降到 34%，把宽度还给标题与备注；
     * 内容列仍是全表最宽（1366 下 417px，第二宽的「操作」只有 236px）。
     */
    const content = Math.max(320, Math.round(avail * 0.34))
    const title = Math.max(160, Math.round(avail * 0.13))
    const noteWant = avail - FIXED - content - title - 1
    const note = noteWant < 100 ? 100 : noteWant
    const contentFinal = Math.max(320, avail - FIXED - title - note - 1)
    base = { seq: SEQ, title, content: contentFinal, note, node: NODE, created: CREATED, ops: OPS }
  } else {
    // 增补 v2 第 19.1 节：勾选列 48px 也从可用宽度里扣掉（66 序号 + 150 录入时间 + 250 操作 + 48 勾选）
    const rest = Math.max(430, avail - (66 + 150 + 250 + 48) - 1)
    const title = Math.round(rest * 0.38)
    const note = Math.round(rest * 0.33)
    const node = Math.max(120, rest - title - note)
    base = { seq: 66, title, note, node, created: 150, ops: 250 }
  }
  return { ...base, ...listStore.colOverrides }
})

/** 拖动列头分隔线结束：记住新宽度（仅内存），刷新即回默认 */
function onHeaderDragend(newWidth, oldWidth, column) {
  const key = COL_KEY_BY_LABEL[column && column.label]
  if (!key) return
  listStore.setColWidth(key, newWidth)
}

function truncate(text, n) {
  if (!text) return '（无正文）'
  return text.length > n ? text.slice(0, n) + '…' : text
}

function myUnit(row) {
  if (!Array.isArray(row.units)) return null
  return row.units.find((u) => u.orgId === auth.orgId) || null
}
function myStatus(row) {
  return myUnit(row)?.status || ''
}
function myStatusText(row) {
  return myUnit(row)?.statusText || '无本单位记录'
}
function canAccept(row) {
  return auth.isUnit && ['UNVIEWED', 'VIEWED'].includes(myStatus(row))
}
function canUnitComplete(row) {
  return auth.isUnit && myStatus(row) === 'ACCEPTED'
}

function rowClassName({ row }) {
  const cls = []
  // 增补 v2 第 25.4 节：置顶行加左侧竖条，与 highlight 的橙色竖条区分（置顶是深蓝）
  if (row.pinned) cls.push('row-pinned')
  if (row.highlight) cls.push('row-highlight')
  if (focusId.value && row.id === focusId.value) cls.push('row-focus')
  return cls.join(' ')
}

/** 列表与跨页全选共用的筛选参数（不含分页） */
function filterParams() {
  return {
    tab: tab.value,
    workTypes: [...workTypes.value],
    view: view.value,
    sort: sort.value,
    order: order.value,
    keyword: keyword.value.trim()
  }
}

/** 把 pickedIds 回写到表格勾选态（清空后按 id 重新勾上当前页命中的行） */
async function reflectSelection() {
  const t = tableRef.value
  if (!t) return
  await nextTick()
  selectionSyncLock = true
  try {
    t.clearSelection()
    const set = new Set(pickedIds.value.map(Number))
    if (set.size) {
      ;(displayItems.value || []).forEach((row) => {
        if (set.has(Number(row.id))) t.toggleRowSelection(row, true)
      })
    }
  } finally {
    selectionSyncLock = false
  }
}

/** 用户手动勾选/取消单行 → 按 id 集合增删（跨页已选的其它 id 不受影响） */
function onSelect(selection, row) {
  if (selectionSyncLock || dataReplacing) return
  const id = Number(row.id)
  const set = new Set(pickedIds.value.map(Number))
  if ((selection || []).some((r) => Number(r.id) === id)) set.add(id)
  else set.delete(id)
  pickedIds.value = [...set]
  crossAll.value = false
}

/** 用户点表头 checkbox = 当前页全选/全不选 */
function onSelectAll(selection) {
  if (selectionSyncLock || dataReplacing) return
  const rows = selection || []
  if (!rows.length) {
    pickedIds.value = []
    crossAll.value = false
    return
  }
  const set = new Set(pickedIds.value.map(Number))
  ;(displayItems.value || []).forEach((r) => set.add(Number(r.id)))
  pickedIds.value = [...set]
  crossAll.value = false
}

/** 清空已选（切 Tab / 改筛选 / 翻页 / 改排序，以及「取消选择」按钮） */
function clearSelection() {
  const had = pickedIds.value.length > 0
  pickedIds.value = []
  crossAll.value = false
  const t = tableRef.value
  if (t) {
    selectionSyncLock = true
    try {
      t.clearSelection()
    } finally {
      selectionSyncLock = false
    }
  }
  return had
}

/** 跨页全选：拿当前筛选条件下的全部 id（与列表同参数） */
async function selectAllAcrossPages() {
  if (crossLoading.value) return
  crossLoading.value = true
  try {
    const ids = await noticeApi.ids(filterParams())
    if (!Array.isArray(ids) || !ids.length) {
      ElMessage.warning('没取到可选择的 id（当前筛选下可能没有数据），请刷新后重试')
      return
    }
    pickedIds.value = ids.slice()
    crossAll.value = true
    await reflectSelection()
    ElMessage.success(`已选择全部 ${ids.length} 条`)
  } catch (e) {
    const msg = e?.message || '获取全部 id 失败'
    if (e?.status === 404 || /404/.test(msg)) {
      ElMessage.error(`「全选所有页」接口暂不可用（${msg}），可先分页勾选后批量处理`)
    } else {
      ElMessage.error(msg)
    }
  } finally {
    crossLoading.value = false
  }
}

function batchApi(kind, ids) {
  switch (kind) {
    case 'complete':
      return noticeApi.batchComplete(ids)
    case 'uncomplete':
      return noticeApi.batchUncomplete(ids)
    // 未指定单位 = 提醒全部接收单位（契约 19.2）
    case 'remind':
      return noticeApi.batchRemind(ids)
    case 'delete':
      return noticeApi.batchDelete(ids)
    case 'accept':
      return noticeApi.batchAccept(ids)
    case 'unit-complete':
      return noticeApi.batchUnitComplete(ids)
    case 'unit-uncomplete':
      return noticeApi.batchUnitUncomplete(ids)
    default:
      return Promise.reject(new Error(`未知操作：${kind}`))
  }
}

function escapeHtml(s) {
  return String(s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c])
}

/** 部分成功如实提示：成功 X 条，失败 Y 条 + 可折叠的失败原因 */
function showBatchResult(kind, ok, bad) {
  const label = BATCH_LABELS[kind] || '批量操作'
  if (!bad.length) {
    ElMessage.success(`${label}成功 ${ok.length} 条`)
    return
  }
  const items = bad
    .map((f) => `<li><b>#${escapeHtml(f?.id ?? '?')}</b> ${escapeHtml(f?.reason || '未知原因')}</li>`)
    .join('')
  const html = `<div style="font-size:17px;line-height:1.75">
      <div><b>成功 ${ok.length} 条，失败 ${bad.length} 条</b></div>
      <details style="margin-top:8px">
        <summary style="cursor:pointer;color:#1f4e79">展开失败原因（${bad.length} 条）</summary>
        <ul style="margin:8px 0 0 18px;padding:0">${items}</ul>
      </details>
    </div>`
  ElMessageBox.alert(html, `${label}结果`, { dangerouslyUseHTMLString: true, confirmButtonText: '知道了' }).catch(() => {})
  ElMessage.warning(`成功 ${ok.length} 条，失败 ${bad.length} 条`)
}

async function runBatch(kind) {
  if (batchBusy.value) return // 防重复点击
  const ids = pickedIds.value.slice()
  if (!ids.length) {
    ElMessage.warning('请先勾选要处理的通知')
    return
  }
  if (ids.length > BATCH_MAX) {
    ElMessage.warning(`单次最多 ${BATCH_MAX} 条，当前已选 ${ids.length} 条，请分批处理`)
    return
  }

  const label = BATCH_LABELS[kind] || '批量操作'
  if (kind === 'delete') {
    try {
      await ElMessageBox.confirm(
        `确认删除已选的 <b>${ids.length}</b> 条通知？<br/>删除后进入「回收站」（3 天后自动清除），期间可在回收站恢复。`,
        '批量删除确认',
        { confirmButtonText: `删除 ${ids.length} 条`, cancelButtonText: '取消', type: 'warning', dangerouslyUseHTMLString: true }
      )
    } catch (e) {
      return
    }
  } else if (kind === 'complete') {
    const multi = multiNodeCount.value
    const extra = multi > 0 ? `<br/>其中 <b>${multi}</b> 条为含 ≥2 个时间节点的多节点通知，所有节点会一并置为完成。` : ''
    const crossNote = crossAll.value ? '<br/>（跨页全选：多节点统计仅覆盖当前页）' : ''
    try {
      await ElMessageBox.confirm(
        `确认将已选的 <b>${ids.length}</b> 条通知标记为整条已完成？<br/>所有节点置为完成，各单位状态置为已完成。${extra}${crossNote}`,
        '批量完成确认',
        { confirmButtonText: '确认完成', cancelButtonText: '取消', type: 'warning', dangerouslyUseHTMLString: true }
      )
    } catch (e) {
      return
    }
  }

  batchBusy.value = kind
  try {
    const res = await batchApi(kind, ids)
    const ok = Array.isArray(res?.succeeded) ? res.succeeded : []
    const bad = Array.isArray(res?.failed) ? res.failed : []
    // 成功项从选择中移除；失败项留在选择里方便重试
    const drop = new Set(ok.map(Number))
    if (drop.size) pickedIds.value = pickedIds.value.filter((id) => !drop.has(Number(id)))
    if (!pickedIds.value.length) crossAll.value = false
    showBatchResult(kind, ok, bad)
    await load({ silent: true })
    await reflectSelection()
  } catch (e) {
    // code=400（超 200 条 / ids 为空）等：后端 message 原样提示
    const msg = e?.message || `${label}失败`
    if (e?.status === 404 || /404/.test(msg)) {
      ElMessage.error(`${label}接口暂不可用（${msg}），后端可能尚未部署该功能，请稍后重试`)
    } else {
      ElMessage.error(msg)
    }
  } finally {
    batchBusy.value = ''
  }
}

async function load(opts = {}) {
  // 「经常性工作」Tab 走自己的组件与接口，不请求 /api/notices（避免无谓请求 + 串数据）
  if (tab.value === 'routine') {
    loading.value = false
    return
  }
  const silent = !!opts.silent
  if (!silent) loading.value = true
  try {
    const res = await noticeApi.list({ ...filterParams(), page: page.value, size: size.value })
    dataReplacing = true
    items.value = res?.items || []
    total.value = res?.total || 0
    lastUpdated.value = nowClock()
    silentError.value = ''
    // 轮询刷新会换掉行对象：勾选态按 pickedIds 重新镜像，避免「已选 N 条但框是空的」
    await reflectSelection()
    dataReplacing = false
    await handleFocusQuery()
  } catch (e) {
    if (silent) silentError.value = e?.message || '未知错误'
    else ElMessage.error(e?.message || '加载通知列表失败')
  } finally {
    dataReplacing = false
    loading.value = false
  }
}

/** 录入保存后跳回：/notices?focus=<id>，高亮并滚动到该行 */
async function handleFocusQuery() {
  if (focusHandled) return
  const raw = route.query.focus
  if (!raw) return
  const id = Number(raw)
  if (!Number.isFinite(id)) return
  focusHandled = true
  focusId.value = id
  await nextTick()
  const el = document.querySelector('.row-focus')
  if (el && el.scrollIntoView) el.scrollIntoView({ block: 'center', behavior: 'smooth' })
  later(() => {
    focusId.value = null
  }, 3600)
  router.replace({ path: '/notices' })
}

function onFilterChange() {
  clearSelection() // 契约 19.1：改筛选清空已选，防止误操作到看不见的行
  page.value = 1
  scrollToTop()
  // 手动刷新/改筛选：顺手把调度间隔重算一次（静默期也照样请求，契约 34.5）
  poller.recompute()
  load({ silent: false })
}

function onSizeChange() {
  clearSelection()
  page.value = 1
  scrollToTop()
  load({ silent: false })
}

/** 翻页：v-model 已先改 page，这里只需清空已选再载入 */
function onPageChange() {
  clearSelection()
  scrollToTop()
  load({ silent: false })
}

function changeTab(value) {
  if (tab.value === value) return
  clearSelection()
  tab.value = value
  page.value = 1
  scrollToTop()
  // 增补 v2 第 32.1 节：同一页面不允许并存多个轮询定时器。
  // 「经常性工作」Tab 不需要通知列表轮询 —— 切进去就停掉，切回来再起。
  if (value === 'routine') stopPolling()
  else startPolling()
  if (value === 'routine') return
  load({ silent: false })
}

function toggleNodeSort() {
  const idx = SORT_CYCLE.findIndex((x) => x.sort === sort.value && x.order === order.value)
  const next = SORT_CYCLE[(idx + 1) % SORT_CYCLE.length]
  clearSelection()
  sort.value = next.sort
  order.value = next.order
  page.value = 1
  scrollToTop()
  load({ silent: false })
}

function goNew() {
  router.push('/notices/new')
}

/* 增补 v2 第 22.5 节：值班日记导出（仅中心级 HQ）。
 * 走 axios + responseType:'blob'（接口要 Authorization: Bearer，<a href> 直跳带不了 token），
 * 文件名从 Content-Disposition 解析；后端未就绪时只给中文提示，不白屏、不抛未捕获异常。 */
const diaryExporting = ref(false)

/** 从 Content-Disposition 取文件名：优先 filename*=UTF-8''（urlencoded），回退 filename */
function diaryFilenameFrom(disposition, fallback) {
  if (!disposition) return fallback
  const star = /filename\*=UTF-8''([^;]+)/i.exec(disposition)
  if (star && star[1]) {
    try {
      return decodeURIComponent(star[1].trim())
    } catch (e) {
      /* 解码失败则落到下面的普通 filename */
    }
  }
  const plain = /filename="?([^";]+)"?/i.exec(disposition)
  if (plain && plain[1]) return plain[1].trim()
  return fallback
}

function diaryStamp(dateStr) {
  // 有选中日期就用它（导出哪一天的文件名就是哪一天），否则退回今天
  const d = dateStr ? new Date(`${dateStr}T00:00:00`) : new Date()
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}${p(d.getMonth() + 1)}${p(d.getDate())}`
}

/** 触发浏览器下载（blob → createObjectURL → 隐藏 a 点击 → 释放） */
function saveDiaryBlob(blob, filename) {
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  a.rel = 'noopener'
  a.style.display = 'none'
  document.body.appendChild(a)
  a.click()
  document.body.removeChild(a)
  setTimeout(() => URL.revokeObjectURL(url), 3000)
}

/**
 * 后端业务错误可能被包成 blob（HTTP 200 + {code:403,...}）。
 * 先嗅首字节再读文本：.docx 是 ZIP（魔数 PK），不该把几 MB 二进制当字符串读。
 */
async function diaryEnvelopeFrom(blob) {
  if (!blob || typeof blob.size !== 'number' || !blob.size) return null
  try {
    const head = await blob.slice(0, 1).text()
    if (!/^[\s\[{]/.test(head)) return null
    const body = JSON.parse(await blob.text())
    return body && typeof body === 'object' ? body : null
  } catch (e) {
    return null
  }
}

/** 403/404/网络错误 → 中文文案 */
function diaryExportErrorMessage(e) {
  const status = e?.status
  const code = e?.code
  if (status === 403 || code === 403) return '仅中心级账号可导出值班日记'
  if (status === 404 || code === 404) return '后端未部署值班日记导出接口'
  const raw = String(e?.message || '').trim()
  if (!status && !code) return raw ? `导出失败：${raw}` : '导出失败：网络异常或后端未启动'
  return raw || `导出失败（HTTP ${status}）`
}

async function onExportDiary() {
  if (diaryExporting.value) return // 防重复点击
  diaryExporting.value = true
  try {
    const res = await diaryApi.export()
    if (res?.status === 204) {
      throw Object.assign(new Error('后端未返回文件内容（204 空响应）'), { status: 204 })
    }
    const blob = res?.data
    if (!blob || typeof blob.size !== 'number') throw new Error('后端未返回文件内容')

    // 错误被包成 blob：当场识别并把 message 显示出来，绝不让用户下到一份错误 JSON
    const body = await diaryEnvelopeFrom(blob)
    if (body) {
      if (body.code === 403) throw Object.assign(new Error('仅中心级账号可导出值班日记'), { code: 403 })
      if (body.code === 404) throw Object.assign(new Error('后端未部署值班日记导出接口'), { code: 404 })
      if (body.code !== 0) throw Object.assign(new Error(body.message || '导出失败'), { code: body.code })
      throw new Error('后端返回了 JSON 而不是 Word 文件')
    }
    if (!blob.size) throw new Error('导出文件为空，请稍后重试')

    const headers = res?.headers || {}
    const disposition = headers['content-disposition'] || headers['Content-Disposition'] || ''
    const filename = diaryFilenameFrom(disposition, `值班日记-${diaryStamp()}.docx`)
    saveDiaryBlob(blob, filename)
    ElMessage.success(`已开始下载 ${filename}`)
  } catch (e) {
    ElMessage.error(diaryExportErrorMessage(e))
  } finally {
    diaryExporting.value = false
  }
}

/** 增补 v2 第 18.3 节：回收站（仅 HQ/ADMIN，路由守卫同样限制） */
function goRecycle() {
  router.push('/recycle')
}
function goDetail(row) {
  // 增补 v2 第 32.4 节：打开详情后端会删掉本账号的 notice_changed 行；
  // 返回列表时若后端稍后才生效，这里本地也置 false 并记进 store，保证标签立刻消失。
  clearChangedLocally(row)
  router.push(`/notices/${row.id}`)
}

/** 列表行是否显示「有改动」：服务端 hasChanged && 本页没打开过该详情 */
function showChanged(row) {
  return !!row && row.hasChanged === true && !listStore.changedCleared.includes(Number(row.id))
}

function clearChangedLocally(row) {
  if (!row) return
  row.hasChanged = false
  listStore.markChangedCleared(row.id)
}

async function withBusy(row, fn) {
  if (busyId.value) return
  busyId.value = row.id
  try {
    await fn()
    await load({ silent: true })
  } catch (e) {
    ElMessage.error(e?.message || '操作失败')
  } finally {
    busyId.value = null
  }
}

async function doComplete(row) {
  try {
    await ElMessageBox.confirm(
      `确认将「${row.title}」标记为整条已完成？\n（所有节点将置为完成，各单位状态置为已完成）`,
      '整条已完成',
      { confirmButtonText: '确认', cancelButtonText: '取消', type: 'warning' }
    )
  } catch (e) {
    return
  }
  /*
   * 增补 v2 第 18.4 节：多节点通知「整条完成」前再多一道确认，
   * 避免手指一滑把「完成某个节点」误触成「整条全部完成」（nodeCount ≤ 1 保持原交互，不打扰）。
   */
  const nodeCount = Number(row.nodeCount || 0)
  if (nodeCount >= 2) {
    try {
      await ElMessageBox.confirm(
        `该通知含 ${nodeCount} 个时间节点，确认将整条通知标记为已完成？所有节点会一并置为完成。`,
        '多节点确认',
        { confirmButtonText: '确认', cancelButtonText: '取消', type: 'warning' }
      )
    } catch (e) {
      return
    }
  }
  withBusy(row, () => noticeApi.complete(row.id))
}

async function doUncomplete(row) {
  try {
    await ElMessageBox.confirm(`确认撤回「${row.title}」的完成状态？\n（各单位状态回到已受理，节点完成状态不变）`, '撤回完成', {
      confirmButtonText: '确认撤回',
      cancelButtonText: '取消',
      type: 'warning'
    })
  } catch (e) {
    return
  }
  withBusy(row, () => noticeApi.uncomplete(row.id))
}

function doAccept(row) {
  withBusy(row, async () => {
    await noticeApi.accept(row.id)
    ElMessage.success('已受理')
  })
}

function doUnitComplete(row) {
  withBusy(row, async () => {
    await noticeApi.unitComplete(row.id)
    ElMessage.success('本单位已完成')
  })
}

function doUnitUncomplete(row) {
  withBusy(row, async () => {
    await noticeApi.unitUncomplete(row.id)
    ElMessage.success('已撤回本单位完成')
  })
}

function startPolling() {
  poller.start()
}
function stopPolling() {
  poller.stop()
}
function onVisibilityChange() {
  if (tab.value === 'routine') return
  // 切回前台照拉一次：夜间静默期也允许（契约 34.5「用户切回前台或手动点刷新仍可拉取」）
  if (document.visibilityState === 'visible') {
    poller.recompute()
    load({ silent: true })
  }
}

let resizeObserver = null

function measureTable() {
  const el = tableRef.value && tableRef.value.$el
  if (el && el.clientWidth) tableWidth.value = el.clientWidth
}

/** 把当前列表状态写回 store（只在内存，供"返回上级"恢复用） */
function persistFilters() {
  listStore.saveFilters({
    tab: tab.value,
    workTypes: [...workTypes.value],
    view: view.value,
    sort: sort.value,
    order: order.value,
    keyword: keyword.value,
    page: page.value,
    size: size.value
  })
}

function currentScrollTop() {
  return window.scrollY || document.documentElement.scrollTop || document.body.scrollTop || 0
}

/** 恢复离开列表时的滚动位置：等数据渲染完（行高确定）再滚，两次兜底防止被截断 */
async function restoreScroll() {
  persistFilters()
  const top = listStore.scrollTop
  if (!top) return
  await nextTick()
  // 数据渲染完成前文档还不够高，scrollTo 会被截断：分几帧重试，直到落到目标位置或文档确实不够长
  for (let i = 0; i < 6; i++) {
    window.scrollTo(0, top)
    if (Math.abs(currentScrollTop() - top) <= 2) break
    await new Promise((resolve) => later(resolve, 80))
  }
}

/** 换 Tab / 筛选 / 排序 / 翻页 → 新视图从头看 */
function scrollToTop() {
  listStore.saveScroll(0)
  window.scrollTo(0, 0)
}

onMounted(async () => {
  // 关掉浏览器自带的滚动恢复，改由 store 精确恢复，避免两边打架
  if ('scrollRestoration' in history) history.scrollRestoration = 'manual'
  // 「经常性工作」Tab 进来时先不启通知轮询（该 Tab 不请求 /api/notices）
  if (tab.value !== 'routine') startPolling()
  document.addEventListener('visibilitychange', onVisibilityChange)
  nextTick(() => {
    measureTable()
    if (typeof ResizeObserver === 'function') {
      resizeObserver = new ResizeObserver(measureTable)
      if (tableRef.value && tableRef.value.$el) resizeObserver.observe(tableRef.value.$el)
    }
  })
  window.addEventListener('resize', measureTable)
  await load({ silent: false })
  await restoreScroll()
})

// 任何筛选条件变化都同步进 store；离开页面前还会再写一次
watch([tab, workTypes, view, sort, order, keyword, page, size], persistFilters, { deep: true })

// 简略/详细切换会改变列数，等 DOM 更新后再量一次宽度；列宽/滚动条要到下一帧才稳定，故再兜一次
watch(view, () => {
  nextTick(measureTable)
  requestAnimationFrame(measureTable)
})

// 从录入页保存回来时（/notices?focus=<id>）重新载入并定位高亮
watch(
  () => route.query.focus,
  (v) => {
    if (!v) return
    focusHandled = false
    // 录入后回到列表要定位新通知；若当前停在「经常性工作」Tab（该 Tab 不请求 /api/notices）先切回全部
    if (tab.value === 'routine') {
      tab.value = 'all'
      startPolling()
    }
    load({ silent: false })
  }
)

onBeforeUnmount(() => {
  // 先记下观看位置，返回时（含浏览器后退）才能回到原处
  persistFilters()
  listStore.saveScroll(currentScrollTop())
  stopPolling()
  clearPendingTimers()
  document.removeEventListener('visibilitychange', onVisibilityChange)
  window.removeEventListener('resize', measureTable)
  if (resizeObserver) resizeObserver.disconnect()
  resizeObserver = null
})
</script>

<style scoped>
/* 列表页：主区（表格）与记事本并排；卡片吃满剩余宽度，记事本宽度由它自己定 */
.page-wrap--list {
  display: flex;
  align-items: flex-start;
  gap: 16px;
}

.page-wrap--list .card {
  flex: 1 1 auto;
  min-width: 0;
}

.card {
  border-radius: 10px;
}

.bar {
  display: flex;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;
  padding-bottom: 12px;
  border-bottom: 1px solid #eef1f5;
}

/* Tab：胶囊样式，选中主色实底白字（11.2） */
.tabs {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.tab {
  padding: 8px 20px;
  border-radius: 999px;
  background: #eef1f5;
  font-size: 19px;
  font-weight: 600;
  color: #4e5969;
  cursor: pointer;
  user-select: none;
  line-height: 1.5;
  transition: background 0.15s ease, color 0.15s ease;
}

.tab:hover {
  background: #e2e8f0;
  color: #1f4e79;
}

.tab.on {
  background: var(--brand);
  color: #fff;
  box-shadow: 0 2px 6px rgba(31, 78, 121, 0.28);
}

.filters {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-left: auto;
  flex-wrap: wrap;
}

.wt :deep(.el-checkbox) {
  margin-right: 12px;
}

.search {
  width: 208px;
}

.status-line {
  padding: 12px 2px 10px;
  font-size: 16px;
  color: #5b6472;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  align-items: center;
}

.status-line .total {
  font-size: 19px;
  font-weight: 700;
  color: #1f2329;
}

.warn {
  color: #c25e00;
}

/* ——— 增补 v2 第 19 节：批量操作条 ——— */
.batch-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  margin: 0 0 12px;
  padding: 10px 14px;
  background: #eef4fa;
  border: 1px solid #c8d8e6;
  border-radius: 10px;
}

.batch-count {
  font-size: 19px;
  font-weight: 700;
  color: #1f4e79;
}

.batch-count b {
  color: #d93026;
}

.batch-link {
  font-size: 17px;
  color: #1f4e79;
  text-decoration: underline;
  cursor: pointer;
  user-select: none;
}

.batch-link.disabled {
  color: #a8abb2;
  cursor: not-allowed;
}

.batch-over {
  font-size: 16px;
  color: #c25e00;
  font-weight: 600;
}

/* 勾选列单元格：收窄左右内边距，48px 足够放下 22px 的复选框 */
.notice-table :deep(.col-sel .cell) {
  padding: 0 6px;
}

.title-line {
  font-size: 19px;
  font-weight: 700;
  line-height: 1.6;
  color: #1f2329;
  /* 增补 v2 第 20 节：标题完整换行，不省略、不裁切 */
  white-space: normal;
  word-break: break-word;
}

.tag-line {
  margin-top: 7px;
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}

/* 增补 v2 第 20 节：备注完整换行显示，不再截断（简略/详细两种模式一致） */
.note-clamp {
  font-size: 17px;
  line-height: 1.6;
  color: #4e5969;
  white-space: normal;
  word-break: break-word;
}

/* 增补 v2 第 27.4 节：原备注 + 各账号备注逐行排，段与段之间留一点缝；原备注颜色略深以便区分 */
.note-cell .note-clamp + .note-clamp {
  margin-top: 4px;
}

.note-cell .note-clamp.note-origin {
  color: #1f2329;
}

/* 详细模式备注列被压窄：收窄内边距多挤出 8px；内容仍完整换行（20 节取消 2 行截断） */
.notice-table.is-full .cell-note .cell {
  padding: 0 8px;
}

/* 详细模式标题列被压窄：状态标签在胶囊内折行，不撑破列宽 */
.notice-table.is-full .tag-line > span {
  white-space: normal;
  max-width: 100%;
  word-break: break-word;
  text-align: center;
}

/* 详细模式：时间节点也拆两行（日期 / 时刻） */
.node-two {
  display: inline-flex;
  flex-direction: column;
  line-height: 1.45;
  max-width: 100%;
}

.node-two .nl {
  white-space: nowrap;
}

/* 多节点逐行列出（增补 v2 第 18.1 节）：每个节点「勾选态 + 时间」一行，标签另起一行 */
.nodes {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.node-row {
  display: flex;
  flex-direction: column;
  gap: 1px;
  max-width: 100%;
}

.node-line {
  display: flex;
  align-items: flex-start;
  gap: 4px;
  max-width: 100%;
}

.node-mark {
  font-size: 17px;
  line-height: 1.6;
  color: #1f4e79;
  flex: none;
}

/* 节点标签：不与时间抢同一行的宽度，长度超出一行也完整换行显示（20 节取消省略） */
.nl-lb {
  padding-left: 24px;
  max-width: 100%;
  font-size: 16px;
  line-height: 1.45;
  color: #4e5969;
  white-space: normal;
  word-break: break-word;
}

/* 已完成的节点：勾选态置绿，和未完成节点区分开 */
.node-mark.done {
  color: #12a150;
}

/* 时间节点列加宽后，标红胶囊收窄左右内边距，保证「☐ + 19px 日期」同行不折断 */
.notice-table .cell-node .node-flag {
  padding: 2px 6px;
}

/* 详细模式列窄：标红胶囊改 17px + 收窄左右内边距，19px 的日期不会被裁 */
.node-flag.node-two {
  font-size: 17px;
  padding: 2px 6px;
  line-height: 1.5;
}

/* 详细模式：录入时间拆两行（日期 / 时刻） */
.created-line {
  font-size: 16px;
  line-height: 1.5;
  color: #4e5969;
  white-space: nowrap;
  word-break: keep-all;
}

.node-meta {
  margin-top: 7px;
  display: flex;
  gap: 6px;
  align-items: center;
  flex-wrap: wrap;
}

.small {
  font-size: 16px;
}

.ops {
  display: flex;
  gap: 8px;
  flex-wrap: nowrap;
  align-items: center;
}

/* Element Plus 给相邻按钮默认 12px 左外边距，改用 flex gap 统一 8px */
.ops :deep(.el-button + .el-button) {
  margin-left: 0;
}

.unit-summary {
  margin-top: 6px;
  font-size: 16px;
  color: #7a8290;
  line-height: 1.7;
}

.pager {
  display: flex;
  justify-content: flex-end;
  padding: 14px 0 10px;
}

/* ————— §50.3 右下角固定悬浮「+ 录入通知」 ————— */
.fab-create {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 0;
  height: 56px;
  min-width: 56px;
  padding: 0 16px;
  font-family: inherit;
  color: #fff;
  background: var(--brand, #1f4e79);
  border: 1px solid var(--brand-dark, #16395b);
  border-radius: 999px;
  box-shadow: 0 6px 18px rgba(15, 40, 64, 0.28);
  cursor: pointer;
  z-index: 30;
  transition: background-color 0.18s ease, box-shadow 0.18s ease;
}

.fab-create:hover {
  background: var(--brand-dark, #16395b);
  box-shadow: 0 8px 22px rgba(15, 40, 64, 0.36);
}

.fab-plus {
  font-size: 30px;
  font-weight: 400;
  line-height: 1;
}

/* 悬停才展开文字（宽度过渡，不推动布局：fixed 悬浮） */
.fab-label {
  max-width: 0;
  overflow: hidden;
  opacity: 0;
  white-space: nowrap;
  font-size: 17px;
  font-weight: 700;
  transition: max-width 0.18s ease, opacity 0.18s ease, margin-left 0.18s ease;
}

.fab-create:hover .fab-label,
.fab-create:focus-visible .fab-label {
  max-width: 140px;
  opacity: 1;
  margin-left: 6px;
}
</style>