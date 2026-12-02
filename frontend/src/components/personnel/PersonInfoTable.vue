<template>
  <div class="tab-body">
    <!-- §43.2 在位率统计条（紧跟 Tab 下方，切换组织同步刷新；不参与列设置与表格滚动） -->
    <InPlaceRateBar :org-id="orgFilter" />

    <!-- 顶部工具条：组织筛选 / 人员类别 / 关键字 / 列设置 / 导出 / 导入 / 新增 -->
    <div class="toolbar">
      <div class="tb-left">
        <el-select
          v-model="orgFilter"
          class="f-org"
          :disabled="unitLocked"
          placeholder="组织"
          data-testid="org-filter"
          @change="onOrgChange"
        >
          <el-option label="全部" value="" />
          <el-option v-for="o in orgs" :key="o.id" :label="o.name" :value="o.id" />
        </el-select>
        <!-- §42.3 人员类别筛选：全部 / 管理人员 / 基层员工 / 未分类 → personType=MANAGER|STAFF|NONE -->
        <el-select
          v-model="personTypeFilter"
          class="f-type"
          placeholder="人员类别"
          data-testid="person-type-filter"
          @change="onPersonTypeChange"
        >
          <el-option v-for="o in personTypeOptions" :key="o.value" :label="o.label" :value="o.value" />
        </el-select>
        <el-input
          v-model="keyword"
          class="f-keyword"
          placeholder="查找：姓名 / 证件号 / 部职别"
          clearable
          data-testid="person-keyword"
          @keyup.enter="reload"
          @clear="reload"
        />
        <el-button :loading="loading" @click="reload">查找</el-button>
      </div>
      <div class="tb-right">
        <el-button :loading="loading" @click="reload">刷新</el-button>
        <el-button data-testid="column-settings-open" @click="settingsVisible = true">列设置</el-button>
        <el-button :loading="exporting" data-testid="person-export" @click="doExport">导出表格</el-button>
        <el-button v-if="canEdit" :loading="importing" data-testid="person-import" @click="openImport">
          导入更新
        </el-button>
        <el-button v-if="canEdit" type="primary" data-testid="person-create" @click="openCreate">
          + 新增人员
        </el-button>
        <input
          ref="fileInput"
          type="file"
          accept=".xlsx,.xls,.csv"
          class="hidden-input"
          data-testid="person-import-input"
          @change="onFileChange"
        />
      </div>
    </div>

    <!-- 后端接口不可用：横幅说清「看到的是本地兜底数据」，并给重试 -->
    <el-alert
      v-if="fallback"
      class="notice"
      type="warning"
      :closable="false"
      show-icon
      title="人员接口暂不可用，当前为本地兜底数据（仅存本机浏览器）"
      data-testid="fallback-banner"
    >
      <div class="err-row">
        <span>
          原因：{{ loadError || '接口未就绪' }}。你在这里看到的行来自本机 localStorage，
          增删改只写本地；后端 §37.4 接口就绪后点「重试」即自动切回真实数据。
        </span>
        <el-button link type="primary" @click="retry">重试</el-button>
        <el-button link type="danger" @click="clearLocal">清空本地兜底数据</el-button>
      </div>
    </el-alert>

    <!-- 导入结果：新增/更新/跳过/失败 + 失败行原因可展开 -->
    <div v-if="importResult" class="import-result" data-testid="import-result">
      <div class="ir-line">
        新增 <b>{{ importResult.inserted }}</b> 条 / 更新 <b>{{ importResult.updated }}</b> 条 / 跳过
        <b>{{ importResult.skipped }}</b> 条 / 失败 <b>{{ importResult.errors.length }}</b> 行
      </div>
      <el-collapse v-if="importResult.errors.length">
        <el-collapse-item :title="`失败 ${importResult.errors.length} 行 · 展开看原因`" name="err">
          <div v-for="(e, i) in importResult.errors" :key="i" class="ir-err">第 {{ e.row }} 行：{{ e.reason }}</div>
        </el-collapse-item>
      </el-collapse>
    </div>
    <el-alert
      v-if="importError"
      class="notice"
      type="error"
      :closable="false"
      show-icon
      :title="importError"
      data-testid="import-error"
    />

    <!-- 表格：列多时在这层容器内部横向滚动；序号列与姓名列 sticky（§37.5） -->
    <el-alert
      v-if="loadError && !fallback"
      class="notice"
      type="error"
      :closable="false"
      show-icon
      :title="`人员信息加载失败：${loadError}`"
    >
      <div class="err-row">
        <span>接口暂不可用时可稍后重试。</span>
        <el-button link type="primary" @click="reload">点击重试</el-button>
      </div>
    </el-alert>

    <div v-if="!loadError || fallback" class="table-shell">
      <!-- §50.2 悬浮左右箭头：左右各留 44px 热区，按钮垂直居中，不遮挡表格内容 -->
      <button
        type="button"
        class="float-nav float-left"
        :class="{ 'is-off': !canScrollLeft }"
        :disabled="!canScrollLeft"
        aria-label="向左翻一列"
        title="向左翻一列"
        data-testid="table-scroll-left"
        @click.stop.prevent="scrollOneColumn(-1)"
      >
        ◀
      </button>
      <button
        type="button"
        class="float-nav float-right"
        :class="{ 'is-off': !canScrollRight }"
        :disabled="!canScrollRight"
        aria-label="向右翻一列"
        title="向右翻一列"
        data-testid="table-scroll-right"
        @click.stop.prevent="scrollOneColumn(1)"
      >
        ▶
      </button>

      <el-table
        ref="tableRef"
        v-loading="loading"
        class="person-table"
        data-testid="person-table"
        :data="rows"
        border
        row-key="id"
      >
      <el-table-column
        v-for="col in visibleColumns"
        :key="col.key"
        :label="col.label"
        :prop="col.key"
        :width="col.width"
        :align="col.align || 'left'"
        :header-align="col.align || 'left'"
        :class-name="colClass(col)"
        :label-class-name="colClass(col)"
      >
        <template #default="{ row, $index }">
          <span v-if="col.key === 'seq'" class="cell-text num">{{ row.seq ?? rowIndex($index) }}</span>
          <span v-else-if="col.isStatus && col.key === 'stCategory'" class="cell-text status-pill"
                :class="statusPillClass(row)">{{ statusText(row) || '—' }}</span>
          <span v-else-if="col.isStatus" class="cell-text">{{ statusField(row, col.key) || '—' }}</span>
          <span v-else-if="col.isCustom" class="cell-text">{{ customValue(row, col.key) || '—' }}</span>
          <!-- §42.3 人员类别：管理人员 / 基层员工 / — -->
          <span v-else-if="col.key === 'personType'" class="cell-text" data-testid="cell-person-type">
            {{ personTypeTextOf(row) }}
          </span>
          <span v-else class="cell-text">{{ pick(row, col) || '—' }}</span>
        </template>
      </el-table-column>

      <el-table-column v-if="canEdit" label="操作" width="168" class-name="pin-op" label-class-name="pin-op">
        <template #default="{ row }">
          <el-button type="primary" link data-testid="person-edit" @click="openEdit(row)">编辑</el-button>
          <el-button type="danger" link data-testid="person-delete" @click="removeRow(row)">删除</el-button>
        </template>
      </el-table-column>

      <template #empty>
        <div class="empty-state" data-testid="person-empty">
          <div class="empty-text">先导入或新增人员</div>
          <div class="empty-hint">
            本单位人员可点右上角「+ 新增人员」逐条录入，也可以「导入更新」批量导入
            xlsx / csv（表头与本表列名一致，按证件号自动更新）。
          </div>
        </div>
      </template>
      </el-table>
    </div>

    <div v-if="rows.length" class="pager">
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="size"
        :total="total"
        :page-sizes="[20, 50, 100, 200]"
        layout="total, sizes, prev, pager, next, jumper"
        background
        @current-change="reload"
        @size-change="onSizeChange"
      />
    </div>

    <!-- 列设置（含自定义列新增/删除、列排序） -->
    <ColumnSettingsDialog
      v-model:visible="settingsVisible"
      :columns="allColumns"
      :hidden="hiddenKeys"
      :can-manage="canEdit"
      :pinned-keys="['seq']"
      :adding="addingColumn"
      @update:hidden="onHiddenChange"
      @toggle="onToggleColumn"
      @add-column="addColumn"
      @remove-column="removeColumn"
      @move-column="moveColumn"
    />

    <!-- §47.1 导入更新：部门/技术组只能导到本单位，单位锁定不可选 -->
    <el-dialog v-model="importVisible" title="导入更新人员" width="560px" append-to-body>
      <div class="imp-body">
        <div class="imp-label">导入到单位</div>
        <div v-if="unitLocked" class="imp-locked" data-testid="import-org-locked">
          本单位：{{ ownOrgName }}（部门/技术组只能维护本单位，不可更改）
        </div>
        <el-select v-else v-model="importOrgId" class="imp-select" placeholder="选择单位" data-testid="import-org">
          <el-option v-for="o in orgs" :key="o.id" :label="o.name" :value="o.id" />
        </el-select>
        <div class="imp-hint">
          支持 .xlsx / .xls / .csv，表头与本表列名一致，按「单位 + 证件号」新增或更新。
        </div>
      </div>
      <template #footer>
        <el-button @click="importVisible = false">取消</el-button>
        <el-button type="primary" data-testid="import-pick-file" @click="confirmImport">选择文件并导入</el-button>
      </template>
    </el-dialog>

    <!-- 单条新增 / 编辑（弹窗：字段多，内联编辑会把行撑得很高） -->
    <el-dialog v-model="formVisible" :title="editingId ? '编辑人员' : '新增人员'" width="880px" append-to-body top="6vh">
      <el-form :model="form" label-width="140px" class="edit-form">
        <div class="form-grid">
          <!-- §47.1：部门/技术组只能维护本单位 → 单位字段置灰，固定自己单位 -->
          <el-form-item label="所属单位">
            <el-select
              v-model="form.orgId"
              :disabled="unitLocked"
              placeholder="选择单位"
              style="width: 100%"
              data-testid="form-org"
            >
              <el-option v-for="o in orgs" :key="o.id" :label="o.name" :value="o.id" />
            </el-select>
          </el-form-item>
          <el-form-item v-for="col in EDITABLE_FIXED_COLUMNS" :key="col.key" :label="col.label">
            <el-input v-model="form[col.key]" placeholder="可空" />
          </el-form-item>
          <!-- §42.3 编辑弹窗的人员类别下拉（管理人员 / 基层员工 / 未分类），可手工改 -->
          <el-form-item label="人员类别">
            <el-select v-model="form.personType" placeholder="未分类" style="width: 100%" data-testid="form-person-type">
              <el-option v-for="o in personTypeChoices" :key="o.value" :label="o.label" :value="o.value" />
            </el-select>
          </el-form-item>
          <el-form-item v-for="col in customFormColumns" :key="col.key" :label="col.label">
            <el-input v-model="formExtra[col.key]" :placeholder="`${col.label}（自定义列）`" />
          </el-form-item>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="formVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" data-testid="form-save" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { orgApi, personApi } from '../../api/index.js'
import { useAuthStore } from '../../stores/auth.js'
import { envelopeFromBlob, filenameFromDisposition, saveBlob } from '../../utils/download.js'
import {
  EDITABLE_FIXED_COLUMNS,
  FIXED_COLUMNS,
  PERSON_TYPE_FILTER_OPTIONS,
  PERSON_TYPE_OPTIONS,
  UNIT_OPTIONS,
  buildCsvBlob,
  loadColumnOrder,
  loadHiddenColumns,
  localCreatePerson,
  localDeletePerson,
  localStore,
  localUpdatePerson,
  personTypeTextOf,
  saveColumnOrder,
  saveHiddenColumns,
  todayText,
  STATUS_COLUMNS
} from '../../utils/personnel.js'
import ColumnSettingsDialog from './ColumnSettingsDialog.vue'
import InPlaceRateBar from './InPlaceRateBar.vue'

const auth = useAuthStore()
/**
 * 人员信息维护权限：
 * - §37.1 中心/管理员可维护任意单位；
 * - §47.1 部门/技术组（DEPT）可维护本单位（后端强制 orgId=本单位）；
 * - 访客（GUEST）只读，全部隐藏。
 */
const canEdit = computed(() => auth.isAdmin || auth.isHq || auth.isUnit)
/** §47.1 部门/技术组：单位字段锁死为本单位 */
const unitLocked = computed(() => !auth.isAdmin && !auth.isHq && auth.isUnit)
const ownOrgId = computed(() => (unitLocked.value && auth.orgId ? Number(auth.orgId) : null))
const ownOrgName = computed(() => {
  if (!unitLocked.value) return ''
  const hit = orgs.value.find((o) => Number(o.id) === Number(auth.orgId))
  return hit?.name || auth.orgName || '本单位'
})

const orgs = ref(UNIT_OPTIONS.map((o) => ({ id: o.id, name: o.name })))
const orgFilter = ref('')
const keyword = ref('')
/** §42.3 人员类别筛选：''＝全部，MANAGER / STAFF / NONE */
const personTypeFilter = ref('')
/** 顶部筛选的选项（含「全部」） */
const personTypeOptions = PERSON_TYPE_FILTER_OPTIONS
/** 弹窗下拉的选项（管理人员 / 基层员工 / 未分类，没有「全部」） */
const personTypeChoices = PERSON_TYPE_OPTIONS
const page = ref(1)
const size = ref(50)
const total = ref(0)
const rows = ref([])
const loading = ref(false)
const loadError = ref('')
/** 后端接口不可用 → 切到本地兜底数据层 */
const fallback = ref(false)

/* ————— 列定义与显隐记忆 ————— */
/** 后端 /api/persons/columns 返回的列定义（含固定列）；空数组＝接口不可用，走本地内置列 */
const serverColumns = ref([])
const hiddenKeys = ref(STATUS_COLUMNS.filter((c) => !c.defaultVisible).map((c) => c.key))
const settingsVisible = ref(false)
const addingColumn = ref(false)

/** 本地内置的 16 个固定列（顺序＝§37.2） */
const fallbackColumns = computed(() => FIXED_COLUMNS.map((c) => ({ ...c })))

/** §47.3 列顺序（按账号记忆）：序号列永远最前，其余按用户调过的先后，未出现过的列排末尾 */
const columnOrder = ref([])

function applyOrder(cols) {
  let arr = cols
  if (columnOrder.value.length) {
    const pos = new Map(columnOrder.value.map((k, i) => [k, i]))
    // Array.prototype.sort 自 ES2019 起稳定：未登记过的列保持默认先后
    arr = [...cols].sort((a, b) => {
      const ia = pos.has(a.key) ? pos.get(a.key) : Number.MAX_SAFE_INTEGER
      const ib = pos.has(b.key) ? pos.get(b.key) : Number.MAX_SAFE_INTEGER
      return ia - ib
    })
  }
  const seqIdx = arr.findIndex((c) => c.key === 'seq')
  if (seqIdx > 0) {
    const [seq] = arr.splice(seqIdx, 1)
    arr.unshift(seq)
  }
  return arr
}

/**
 * 全部列：优先用后端列定义（列名/顺序/自定义列以服务端为准），
 * 接口不可用时退回本地内置固定列 + 本机自定义列；最后套一层「用户调整过的顺序」。
 */
const allColumns = computed(() => {
  const withStatus = (cols) => {
    const customs = cols.filter((c) => c.isCustom)
    const base = cols.filter((c) => !c.isCustom)
    const st = STATUS_COLUMNS.map((c) => ({
      key: c.key, label: c.label, width: c.width, align: 'left',
      displayOnly: true, isCustom: false, isStatus: true, pin: ''
    }))
    return [...base, ...st, ...customs]
  }
  if (serverColumns.value.length) {
    return applyOrder(withStatus(serverColumns.value.map((c) => {
      const fixed = FIXED_COLUMNS.find((f) => f.key === c.key)
      return {
        key: c.key,
        label: c.label,
        isCustom: !!c.isCustom,
        id: c.id,
        displayOnly: !!c.displayOnly,
        width: fixed ? fixed.width : 150,
        align: fixed ? fixed.align : 'left',
        pin: fixed ? fixed.pin : ''
      }
    })))
  }
  return applyOrder(withStatus([
    ...fallbackColumns.value,
    ...localStore.customColumns().map((c) => ({ key: c.colKey, label: c.colLabel, width: 150, isCustom: true, id: c.id }))
  ]))
})

const visibleColumns = computed(() => allColumns.value.filter((c) => !hiddenKeys.value.includes(c.key)))

/** 自定义列的「展示态」：{key, label}。弹层表单与取值统一用它 */
const customFormColumns = computed(() =>
  allColumns.value.filter((c) => c.isCustom).map((c) => ({ key: c.key, label: c.label }))
)

/** 列显隐按「账号 + 当前单位维度」分开记（任务要求：按账号 + 单位维度） */
const storeOrgKey = computed(() => (orgFilter.value === '' ? 'all' : orgFilter.value))
const storeUserKey = computed(() => auth.user?.username || 'anon')

/** §47.3：列顺序按账号记忆（换账号立刻换一套顺序） */
function reloadColumnOrder() {
  columnOrder.value = loadColumnOrder(storeUserKey.value)
}
reloadColumnOrder()

function persistColumnOrder() {
  saveColumnOrder(storeUserKey.value, columnOrder.value)
}

/** 上移 / 下移一列：改的是「全部列」的先后，序号列不参与 */
function moveColumn(key, dir) {
  const keys = allColumns.value.map((c) => c.key)
  const i = keys.indexOf(key)
  const j = i + dir
  if (i < 0 || j < 0 || j >= keys.length) return
  if (key === 'seq' || keys[j] === 'seq') return
  const next = [...keys]
  const tmp = next[i]
  next[i] = next[j]
  next[j] = tmp
  columnOrder.value = next
  persistColumnOrder()
}

/** 首次加载无本地记忆时，用后端 visibleDefault 决定初始可见性 */
function loadHidden() {
  const stored = loadHiddenColumns(storeUserKey.value, storeOrgKey.value)
  if (Array.isArray(stored) && stored.length) {
    hiddenKeys.value = stored
    return
  }
  const defaultHidden = allColumns.value.filter((c) => c.visibleDefault === false).map((c) => c.key)
  hiddenKeys.value = defaultHidden
}

function persistHidden() {
  saveHiddenColumns(storeUserKey.value, storeOrgKey.value, hiddenKeys.value)
}

function onHiddenChange(next) {
  hiddenKeys.value = Array.isArray(next) ? next : []
  persistHidden()
}

/** 单列勾选/取消：以当前集合为基准增删，避免连点时互相覆盖 */
function onToggleColumn(key, checked) {
  const set = new Set(hiddenKeys.value)
  if (checked) set.delete(key)
  else set.add(key)
  hiddenKeys.value = [...set]
  persistHidden()
}

/* ————— §47.2 左右箭头翻列（只滚这张表） ————— */
const tableRef = ref(null)
const canScrollLeft = ref(false)
const canScrollRight = ref(false)
let scrollerEl = null

/** Element Plus 的横向滚动容器：优先 el-scrollbar__wrap，退回 body-wrapper */
function findScroller() {
  const root = tableRef.value?.$el
  if (!root) return null
  const cands = root.querySelectorAll('.el-scrollbar__wrap, .el-table__body-wrapper')
  for (const el of cands) {
    if (el && el.scrollWidth > el.clientWidth + 1) return el
  }
  return cands[0] || null
}

function updateScrollState() {
  const el = scrollerEl
  if (!el) {
    canScrollLeft.value = false
    canScrollRight.value = false
    return
  }
  canScrollLeft.value = el.scrollLeft > 1
  canScrollRight.value = el.scrollLeft + el.clientWidth < el.scrollWidth - 1
}

function onTableScroll() {
  updateScrollState()
}

/** 绑定滚动容器（表格重建 / 列变化后需要重绑） */
async function bindScroller() {
  await nextTick()
  const el = findScroller()
  if (!el) return
  if (scrollerEl !== el) {
    scrollerEl?.removeEventListener('scroll', onTableScroll)
    scrollerEl = el
    el.addEventListener('scroll', onTableScroll, { passive: true })
  }
  updateScrollState()
}

/** 一次滚一列宽：取当前可见列的平均宽度（退不到就用 120） */
function oneColumnWidth() {
  const widths = visibleColumns.value.map((c) => Number(c.width)).filter((n) => n > 0)
  if (!widths.length) return 120
  return Math.max(80, Math.round(widths.reduce((a, b) => a + b, 0) / widths.length))
}

function scrollOneColumn(dir) {
  if (!scrollerEl) bindScroller()
  const el = scrollerEl
  if (!el) return
  const max = el.scrollWidth - el.clientWidth
  const target = Math.max(0, Math.min(max, el.scrollLeft + dir * oneColumnWidth()))
  if (typeof el.scrollTo === 'function') el.scrollTo({ left: target, behavior: 'smooth' })
  else el.scrollLeft = target
  // 平滑滚动要一会儿才停；结束后刷一次两端状态
  window.setTimeout(updateScrollState, 420)
}

/* ————— 单元格取值 ————— */
/** §39：当前状态的展示文案（分类·类型） */
function statusText(row) {
  const st = row && row.status
  if (!st) return ''
  const c = st.categoryText || (st.category === 'IN_PLACE' ? '在位' : st.category === 'ABSENT' ? '不在位' : '')
  const ty = st.typeText || ''
  return c && ty ? `${c}·${ty}` : (c || ty)
}

/** §39：状态各列取值 */
function statusField(row, key) {
  const st = row && row.status
  if (!st) return ''
  if (key === 'stLocation') return st.location || ''
  if (key === 'stLeave') return fmtMinute(st.leaveTime)
  if (key === 'stReturn') return fmtMinute(st.returnTime)
  if (key === 'stManager') return st.manager || ''
  if (key === 'stPhone') return st.phone || ''
  return ''
}

/** §39：状态格底色（只给这一格上色，不整行染） */
function statusPillClass(row) {
  const c = row && row.status && row.status.rowColor
  if (c === 'YELLOW') return 'st-yellow'
  if (c === 'RED') return 'st-red'
  return ''
}

function fmtMinute(v) {
  if (!v) return ''
  return String(v).replace('T', ' ').slice(0, 16)
}

function pick(row, col) {
  if (!row) return ''
  const v = row[col.key] !== undefined && row[col.key] !== null ? row[col.key] : row[col.snake]
  return v === undefined || v === null ? '' : v
}

/** 自定义列的值：后端放在 extras 里（§37.2 person_extra），也兼容扁平返回 */
function customValue(row, colKey) {
  if (!row) return ''
  const ex = row.extras || row.extra || null
  if (ex && ex[colKey] !== undefined && ex[colKey] !== null && ex[colKey] !== '') return ex[colKey]
  const v = row[colKey]
  return v === undefined || v === null ? '' : v
}

function colClass(col) {
  const cls = []
  if (col.pin) cls.push(col.pin)
  if (col.isCustom) cls.push('cell-custom')
  return cls.join(' ')
}

function rowIndex(i) {
  return (page.value - 1) * size.value + i + 1
}

/* ————— 数据加载 ————— */
function isNotReady(e) {
  const s = e?.status ?? (typeof e?.code === 'number' ? e.code : null)
  if (!s) return true // 网络层错误（后端未启动 / 代理失败）
  return [404, 500, 502, 503, 504].includes(s)
}

async function loadOrgs() {
  try {
    const list = await orgApi.list()
    const arr = Array.isArray(list) ? list : list?.list || []
    if (arr.length) orgs.value = arr.map((o) => ({ id: o.id, name: o.name }))
  } catch (e) {
    /* 组织接口也不可用时用内置 4 个单位，保证筛选器可用 */
  }
}

function applyLocal() {
  let arr = localStore.persons()
  const orgId = Number(orgFilter.value || 0)
  if (orgId) arr = arr.filter((r) => Number(r.orgId) === orgId)
  // §42.3：兜底数据也要按人员类别筛（接口不可用时界面口径不能变）
  const t = personTypeFilter.value
  if (t) {
    arr = arr.filter((r) => {
      const code = String(r.personType ?? r.person_type ?? '').toUpperCase()
      if (t === 'NONE') return !code
      return code === t
    })
  }
  const kw = keyword.value.trim()
  if (kw) arr = arr.filter((r) => JSON.stringify(r).includes(kw))
  total.value = arr.length
  const start = (page.value - 1) * size.value
  rows.value = arr.slice(start, start + size.value)
}

async function loadColumns() {
  try {
    const data = await personApi.columns()
    const arr = Array.isArray(data) ? data : data?.list || []
    serverColumns.value = arr
      .map((c) => ({
        id: c.id,
        key: c.key || c.colKey || c.col_key,
        label: c.label || c.colLabel || c.col_label,
        isCustom: c.isCustom === true || c.isCustom === 1 || c.is_custom === true || c.is_custom === 1,
        displayOnly: !!c.displayOnly,
        visibleDefault: c.visibleDefault
      }))
      .filter((c) => c.key && c.label)
  } catch (e) {
    serverColumns.value = []
  }
}

async function reload() {
  loading.value = true
  loadError.value = ''
  try {
    const data = await personApi.list({
      orgId: orgFilter.value === '' ? undefined : orgFilter.value,
      personType: personTypeFilter.value || undefined,
      keyword: keyword.value.trim() || undefined,
      page: page.value,
      size: size.value
    })
    const arr = Array.isArray(data) ? data : data?.items || data?.list || data?.records || []
    rows.value = arr
    total.value = Number(data?.total ?? arr.length)
    fallback.value = false
  } catch (e) {
    if (isNotReady(e)) {
      fallback.value = true
      loadError.value = e?.message || '接口未就绪'
      applyLocal()
    } else {
      fallback.value = false
      loadError.value = e?.message || '加载失败'
      rows.value = []
      total.value = 0
    }
  } finally {
    loading.value = false
  }
}

async function retry() {
  fallback.value = false
  await loadColumns()
  await reload()
}

function clearLocal() {
  ElMessageBox.confirm(
    '这只会清空本机浏览器里的兜底数据（人员、在位状态、自定义列），不影响后端。确定清空？',
    '清空本地兜底数据',
    { type: 'warning', confirmButtonText: '清空', cancelButtonText: '取消' }
  )
    .then(async () => {
      localStore.clearAll()
      await reload()
      ElMessage.success('已清空本地兜底数据')
    })
    .catch(() => {})
}

function onOrgChange() {
  page.value = 1
  loadHidden()
  reload()
}

/** §42.3 人员类别筛选变化 → 重新按 personType 请求（兜底模式在前端筛） */
function onPersonTypeChange() {
  page.value = 1
  reload()
}

function onSizeChange() {
  page.value = 1
  reload()
}

/* ————— 自定义列 ————— */
async function addColumn(label) {
  addingColumn.value = true
  try {
    if (fallback.value) throw Object.assign(new Error('接口未就绪'), { status: 404 })
    const res = await personApi.addColumn({ label, visibleDefault: true, isCustom: true })
    await loadColumns()
    if (res && (res.key || res.colKey)) {
      // 新增成功后确保它是可见的（用户刚加的列不该被历史设置藏起来）
      const key = res.key || res.colKey
      hiddenKeys.value = hiddenKeys.value.filter((k) => k !== key)
      persistHidden()
    }
    ElMessage.success(`已新增列「${label}」`)
  } catch (e) {
    if (isNotReady(e)) {
      // 兜底：自定义列只存在本机，新增后立刻出现在表头
      const existing = allColumns.value.map((c) => c.key)
      let key = `c_${String(label).trim().replace(/[^\w\u4e00-\u9fa5]/g, '').slice(0, 12) || 'col'}`
      let i = 2
      while (existing.includes(key)) key = `${key.replace(/_\d+$/, '')}_${i++}`
      localStore.saveCustomColumns([...localStore.customColumns(), { id: `lc-${Date.now()}`, colKey: key, colLabel: label }])
      fallback.value = true
      hiddenKeys.value = hiddenKeys.value.filter((k) => k !== key)
      persistHidden()
      ElMessage.success(`已新增列「${label}」（本地兜底：仅存本机浏览器）`)
    } else {
      ElMessage.error(`新增列失败：${e?.message || '未知错误'}`)
    }
  } finally {
    addingColumn.value = false
  }
}

async function removeColumn(col) {
  try {
    await ElMessageBox.confirm(`删除自定义列「${col.label}」？该列已填的值将不再显示。`, '删除列', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    })
  } catch (e) {
    return
  }
  try {
    if (fallback.value || !col.id) throw Object.assign(new Error('接口未就绪'), { status: 404 })
    await personApi.removeColumn(col.id)
    await loadColumns()
  } catch (e) {
    if (isNotReady(e)) {
      localStore.saveCustomColumns(localStore.customColumns().filter((c) => c.colKey !== col.key))
    } else {
      ElMessage.error(`删除列失败：${e?.message || '未知错误'}`)
      return
    }
  }
  hiddenKeys.value = hiddenKeys.value.filter((k) => k !== col.key)
  persistHidden()
  ElMessage.success('已删除该列')
}

/* ————— 新增 / 编辑 / 删除 单条 ————— */
const formVisible = ref(false)
const editingId = ref(null)
const saving = ref(false)
const form = reactive({})
const formExtra = reactive({})

function resetForm() {
  Object.keys(form).forEach((k) => delete form[k])
  Object.keys(formExtra).forEach((k) => delete formExtra[k])
  EDITABLE_FIXED_COLUMNS.forEach((c) => {
    form[c.key] = ''
  })
  // §42.3：人员类别默认「未分类」＝不写库（后端 body 里 null 表示未分类）
  form.personType = ''
  // §47.1：部门/技术组固定本单位，中心/管理员按当前筛选或自己单位兜底
  form.orgId = unitLocked.value && ownOrgId.value
    ? ownOrgId.value
    : orgFilter.value !== ''
      ? Number(orgFilter.value)
      : auth.orgId || UNIT_OPTIONS[0].id
  customFormColumns.value.forEach((c) => {
    formExtra[c.key] = ''
  })
}

function openCreate() {
  editingId.value = null
  resetForm()
  formVisible.value = true
}

function openEdit(row) {
  editingId.value = row.id
  resetForm()
  EDITABLE_FIXED_COLUMNS.forEach((c) => {
    form[c.key] = pick(row, c)
  })
  form.orgId = row.orgId ?? form.orgId
  // §47.1：部门/技术组提交的单位一律是本单位（后端强制收口，前端先对齐显示）
  if (unitLocked.value && ownOrgId.value) form.orgId = ownOrgId.value
  // §42.3：下拉预填当前值（后端 personType 为 null／未分类 → NONE，保存时再转 null）
  const code = String(row.personType ?? row.person_type ?? '').toUpperCase()
  form.personType = code === 'MANAGER' || code === 'STAFF' ? code : 'NONE'
  customFormColumns.value.forEach((c) => {
    formExtra[c.key] = customValue(row, c.key) || ''
  })
  formVisible.value = true
}

function buildPayload() {
  // §47.1：DEPT 提交的 orgId 强制本单位（后端另有一道 403/改写，前端不给他别的选择）
  const orgId = unitLocked.value && ownOrgId.value ? ownOrgId.value : Number(form.orgId) || null
  const payload = { orgId }
  EDITABLE_FIXED_COLUMNS.forEach((c) => {
    payload[c.key] = form[c.key] ?? ''
  })
  // §42.3：NONE＝未分类，后端按「不落库」处理（§42.1 未分类存 null）
  payload.personType = form.personType === 'MANAGER' || form.personType === 'STAFF' ? form.personType : null
  // 自定义列的值走后端的 extras（§37.2 person_extra）
  payload.extras = { ...formExtra }
  return payload
}

async function save() {
  if (!form.name || !String(form.name).trim()) {
    ElMessage.warning('姓名不能为空')
    return
  }
  saving.value = true
  const payload = buildPayload()
  const isEdit = !!editingId.value
  try {
    if (fallback.value) {
      saveLocal(payload)
    } else {
      try {
        if (isEdit) await personApi.update(editingId.value, payload)
        else await personApi.create(payload)
      } catch (e) {
        if (isNotReady(e)) {
          fallback.value = true
          loadError.value = e?.message || '接口未就绪'
          saveLocal(payload)
        } else {
          throw e
        }
      }
    }
    formVisible.value = false
    await reload()
    ElMessage.success(isEdit ? '已保存' : '已新增')
  } catch (e) {
    ElMessage.error(`保存失败：${e?.message || '未知错误'}`)
  } finally {
    saving.value = false
  }
}

function saveLocal(payload) {
  if (editingId.value) localUpdatePerson(editingId.value, payload)
  else localCreatePerson(payload)
}

async function removeRow(row) {
  const who = pick(row, { key: 'name', snake: 'name' }) || '该人员'
  try {
    await ElMessageBox.confirm(`删除「${who}」？删除为软删除，后端保留记录。`, '删除人员', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    })
  } catch (e) {
    return
  }
  try {
    if (fallback.value) {
      localDeletePerson(row.id)
    } else {
      try {
        await personApi.remove(row.id)
      } catch (e) {
        if (isNotReady(e)) {
          fallback.value = true
          localDeletePerson(row.id)
        } else {
          throw e
        }
      }
    }
    await reload()
    ElMessage.success('已删除')
  } catch (e) {
    ElMessage.error(`删除失败：${e?.message || '未知错误'}`)
  }
}

/* ————— 导出 ————— */
const exporting = ref(false)

function fallbackFileName(ext) {
  const orgKey =
    orgFilter.value === '' ? '全部' : orgs.value.find((o) => o.id === Number(orgFilter.value))?.name || '全部'
  const d = todayText().replace(/-/g, '')
  return `人员信息-${orgKey}-${d}.${ext}`
}

function noteExport(info) {
  // 验收用钩子：把本次导出的「来源 / 字节数 / 文件名」暴露出来，便于自查与自动化核对
  if (typeof window !== 'undefined') window.__personnelLastExport = info
  // eslint-disable-next-line no-console
  console.info('[personnel-export]', info)
}

async function doExport() {
  exporting.value = true
  // §47.3：导出列顺序＝界面可见列顺序（隐藏列不导出）
  const colKeys = visibleColumns.value.map((c) => c.key).join(',')
  try {
    let res = null
    try {
      res = await personApi.export({
        orgId: orgFilter.value === '' ? undefined : orgFilter.value,
        personType: personTypeFilter.value || undefined,
        keyword: keyword.value.trim() || undefined,
        columns: colKeys
      })
    } catch (e) {
      res = null
      if (!isNotReady(e)) throw e
    }
    if (res) {
      const blob = res.data
      const env = await envelopeFromBlob(blob)
      if (env && env.code !== 0) throw new Error(env.message || '导出被拒绝')
      const name = filenameFromDisposition(res.headers?.['content-disposition'], fallbackFileName('xlsx'))
      saveBlob(blob, name)
      noteExport({ source: 'backend', bytes: blob.size, filename: name, type: blob.type, columns: colKeys })
      ElMessage.success(`已导出 ${name}`)
      return
    }
    // 兜底：接口未就绪时按当前可见列导出 CSV（表头顺序与界面一致）
    const custom = visibleColumns.value.filter((c) => c.key !== 'seq')
    const headers = ['序号', ...custom.map((c) => c.label)]
    const body = rows.value.map((row, i) => [
      row.seq ?? rowIndex(i),
      ...custom.map((c) => {
        if (c.isCustom) return customValue(row, c.key)
        // §42.4：人员类别按中文导出（管理人员/基层员工/未分类），与后端表头口径一致
        if (c.key === 'personType') {
          const txt = personTypeTextOf(row)
          return txt === '—' ? '未分类' : txt
        }
        return pick(row, c)
      })
    ])
    const blob = buildCsvBlob(headers, body)
    const name = fallbackFileName('csv')
    saveBlob(blob, name)
    noteExport({ source: 'local-fallback', bytes: blob.size, filename: name, type: blob.type })
    ElMessage.warning(`导出接口未就绪，已导出本地 CSV 兜底：${name}`)
  } catch (e) {
    ElMessage.error(`导出失败：${e?.message || '未知错误'}`)
  } finally {
    exporting.value = false
  }
}

/* ————— 导入 ————— */
const fileInput = ref(null)
const importing = ref(false)
const importResult = ref(null)
const importError = ref('')
/** §47.1 导入目标单位：部门/技术组锁定本单位，中心/管理员可挑 */
const importVisible = ref(false)
const importOrgId = ref(null)

function openImport() {
  importError.value = ''
  importOrgId.value = unitLocked.value
    ? ownOrgId.value
    : orgFilter.value !== ''
      ? Number(orgFilter.value)
      : auth.orgId
        ? Number(auth.orgId)
        : null
  importVisible.value = true
}

function confirmImport() {
  if (!unitLocked.value && !importOrgId.value) {
    ElMessage.warning('请先选择导入到哪个单位')
    return
  }
  importVisible.value = false
  importError.value = ''
  fileInput.value?.click()
}

function onFileChange(ev) {
  const file = ev.target?.files?.[0]
  if (ev.target) ev.target.value = ''
  if (!file) return
  doImport(file)
}

/** 前端能确定的部分自己先校验，免得把明显不对的文件发给后端 */
function checkFile(file) {
  const name = String(file.name || '')
  if (!/\.(xlsx|xls|csv)$/i.test(name)) {
    return `文件格式不支持：${name || '(未命名)'}。只接受 .xlsx / .xls / .csv 格式的人员表格，请另存为 xlsx 后重试。`
  }
  if (file.size === 0) return `文件是空的：${name}`
  return ''
}

async function doImport(file) {
  importResult.value = null
  const bad = checkFile(file)
  if (bad) {
    importError.value = bad
    ElMessage.error(bad)
    return
  }
  // §37.2：导入必须落到一个具体单位（后端按 orgId + 证件号 upsert）。
  // §47.1：部门/技术组一律锁本单位（后端也会强制改写/403），中心/管理员在弹窗里挑。
  const targetOrg = unitLocked.value
    ? ownOrgId.value
    : importOrgId.value
      ? Number(importOrgId.value)
      : orgFilter.value !== ''
        ? Number(orgFilter.value)
        : auth.orgId
          ? Number(auth.orgId)
          : null
  if (!targetOrg) {
    importError.value = '导入前请先选一个具体单位（如 一部）：后端需要按单位 + 证件号匹配人员。'
    ElMessage.warning('请先选择导入到哪个单位')
    return
  }
  importing.value = true
  try {
    let data = null
    try {
      data = await personApi.import(file, targetOrg)
    } catch (e) {
      if (!isNotReady(e)) throw e
      importError.value = `导入接口暂不可用（${e?.message || '接口未就绪'}）：文件已通过格式校验，但后端 §37.4 的 POST /api/persons/import 就绪前无法写库。请后端接口上线后重试。`
      ElMessage.error('导入接口暂不可用（后端 §37.4 尚未实现）')
      return
    }
    const inserted = Number(data?.inserted ?? 0)
    const updated = Number(data?.updated ?? 0)
    const skipped = Number(data?.skipped ?? 0)
    const errors = Array.isArray(data?.errors) ? data.errors : []
    importResult.value = { inserted, updated, skipped, errors }
    ElMessage.success(`导入完成：新增 ${inserted} / 更新 ${updated} / 跳过 ${skipped} / 失败 ${errors.length}`)
    await reload()
  } catch (e) {
    importError.value = `导入失败：${e?.message || '未知错误'}`
    ElMessage.error(importError.value)
  } finally {
    importing.value = false
  }
}

/* ————— 初始化 ————— */
watch(
  () => auth.user?.id,
  () => {
    reloadColumnOrder()
    loadHidden()
    reload()
  }
)

// 表格重建 / 列变化 / 窗口变化后都要重算「能不能左右翻」
watch([rows, visibleColumns], () => bindScroller())
watch(settingsVisible, () => bindScroller())

function onWindowResize() {
  updateScrollState()
}

onMounted(async () => {
  await loadOrgs()
  await loadColumns()
  // §47.1：部门/技术组只看本单位（中心/管理员看全部）
  if (auth.isUnit && auth.orgId) orgFilter.value = Number(auth.orgId)
  loadHidden()
  await reload()
  await bindScroller()
  window.addEventListener('resize', onWindowResize)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', onWindowResize)
  scrollerEl?.removeEventListener('scroll', onTableScroll)
})

defineExpose({
  visibleColumns,
  allColumns,
  rows,
  fallback,
  personTypeFilter,
  personTypeTextOf,
  total,
  canEdit,
  unitLocked,
  ownOrgName,
  canScrollLeft,
  canScrollRight,
  columnOrder
})
</script>

<style scoped>
.tab-body {
  padding-top: 2px;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}

.tb-left,
.tb-right {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.f-org {
  width: 150px;
}

.f-type {
  width: 150px;
}

.f-keyword {
  width: 280px;
}

/* ————— §50.2 悬浮左右箭头：左右 44px 热区 + 圆形半透明深蓝按钮（垂直居中） ————— */
.table-shell {
  position: relative;
  padding: 0 44px;
}

.float-nav {
  position: absolute;
  top: 50%;
  transform: translateY(-50%);
  width: 40px;
  height: 40px;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 0;
  font-family: inherit;
  font-size: 16px;
  line-height: 1;
  color: #fff;
  background: rgba(31, 78, 121, 0.62);
  border: 1px solid rgba(255, 255, 255, 0.55);
  border-radius: 50%;
  box-shadow: 0 2px 8px rgba(15, 40, 64, 0.22);
  cursor: pointer;
  z-index: 6;
  transition: background-color 0.15s ease, opacity 0.15s ease;
}

.float-nav:hover:not(:disabled) {
  background: rgba(31, 78, 121, 0.95);
}

.float-left {
  left: 0;
}

.float-right {
  right: 0;
}

/* 到两端淡出置灰（仍占位，不会让表格宽度跳动） */
.float-nav.is-off,
.float-nav:disabled {
  opacity: 0.28;
  cursor: default;
  box-shadow: none;
}

.imp-body {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.imp-label {
  font-size: 18px;
  font-weight: 600;
  color: #1f4e79;
}

.imp-locked {
  font-size: 17px;
  color: #1f4e79;
  background: #f2f6fa;
  border: 1px dashed #c8d8e6;
  border-radius: 8px;
  padding: 10px 14px;
}

.imp-select {
  width: 100%;
}

.imp-hint {
  font-size: 16px;
  color: #7a8290;
  line-height: 1.7;
}

.hidden-input {
  display: none;
}

.notice {
  margin-bottom: 12px;
}

.err-row {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.import-result {
  margin-bottom: 12px;
  padding: 12px 16px;
  border: 1px solid #b7e3c7;
  background: #f2fbf5;
  border-radius: 10px;
  font-size: 18px;
}

.ir-line b {
  font-size: 20px;
  color: #1f4e79;
}

.ir-err {
  font-size: 17px;
  color: #d93026;
  line-height: 1.9;
}

.person-table {
  width: 100%;
}

.cell-text {
  display: block;
  white-space: normal;
  word-break: break-word;
  line-height: 1.6;
}

.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}

.edit-form {
  max-height: 62vh;
  overflow: auto;
  padding-right: 6px;
}

.form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  column-gap: 18px;
}

.form-grid :deep(.el-form-item) {
  margin-bottom: 14px;
}

/* ——— 序号 / 姓名 手动 sticky ———
   §37.2 的列顺序是「序号、证件号、姓名…」，姓名不是行首连续列，
   Element Plus 的 fixed 只能固定在行首连续列上，所以用 CSS sticky 手工指定 left。 */
.person-table :deep(th.pin-1),
.person-table :deep(td.pin-1),
.person-table :deep(th.pin-2),
.person-table :deep(td.pin-2),
.person-table :deep(th.pin-op),
.person-table :deep(td.pin-op) {
  position: sticky;
  z-index: 3;
}

.person-table :deep(th.pin-1),
.person-table :deep(th.pin-2),
.person-table :deep(th.pin-op) {
  z-index: 4;
  background: #f2f4f7;
}

.person-table :deep(td.pin-1),
.person-table :deep(td.pin-2) {
  background: #fff;
}

/* 右侧固定的操作列也必须不透明：否则下面的「更新时间」等列会从它底下透出来 */
.person-table :deep(td.pin-op) {
  background: #fff;
}

.person-table :deep(td.pin-1),
.person-table :deep(th.pin-1) {
  left: 0;
}

.person-table :deep(td.pin-2),
.person-table :deep(th.pin-2) {
  left: 92px;
  box-shadow: 2px 0 4px -2px rgba(31, 78, 121, 0.28);
}

.person-table :deep(td.pin-op),
.person-table :deep(th.pin-op) {
  right: 0;
  box-shadow: -2px 0 4px -2px rgba(31, 78, 121, 0.28);
}

/* §39：当前状态小胶囊（只给这一格上色） */
.status-pill {
  display: inline-block;
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 17px;
  font-weight: 600;
}
.status-pill.st-yellow {
  background: #fff6c2;
  color: #7a5b00;
}
.status-pill.st-red {
  background: #ffdfdc;
  color: #a3140a;
}
</style>
