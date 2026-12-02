<template>
  <AppLayout>
    <div class="page-wrap">
      <el-card shadow="never" class="card" body-style="padding: 16px 18px 18px">
        <div class="bar">
          <div class="bar-left">
            <span class="page-title">参会任务统计表</span>
            <span class="muted">技术组专属 · 姓名 × 日期矩阵，跨天自动标「（续）」</span>
          </div>
          <div class="bar-right">
            <!-- 增补 v2 第 27.2.5 节：右上日期范围筛选，默认取接口的 minDate~maxDate，清空即回到全量 -->
            <el-date-picker
              v-model="dateRange"
              type="daterange"
              class="dp-range"
              value-format="YYYY-MM-DD"
              format="YYYY-MM-DD"
              start-placeholder="开始日期"
              end-placeholder="结束日期"
              range-separator="至"
              :clearable="true"
              data-testid="filter-daterange"
            />
            <!-- 增补 v2 第 33.2 节：访客只读 —— 录入/编辑/删除全部隐藏（导出属于读操作，保留） -->
            <el-button v-if="!readOnly" type="primary" data-testid="btn-add-record" @click="openCreate">+ 录入</el-button>
            <el-button data-testid="btn-persons" @click="openPersons">人员名单</el-button>
            <el-button :loading="exporting" data-testid="btn-export" @click="onExport">导出表格</el-button>
          </div>
        </div>

        <!-- 顶部筛选（增补 v2 第 26.4 节）：人员范围 / 类型 / 搜索 -->
        <div class="filters">
          <el-select
            v-model="rangeFilter"
            class="f-select"
            data-testid="filter-range"
            @change="reload"
          >
            <el-option label="人员范围：全部" value="all" />
            <el-option label="人员范围：只看有任务的人" value="onlyWithRecords" />
          </el-select>
          <el-select v-model="typeFilter" class="f-select" data-testid="filter-type" @change="reload">
            <el-option label="类型：全部" value="all" />
            <el-option label="类型：只看会议" value="MEETING" />
            <el-option label="类型：只看任务" value="TASK" />
          </el-select>
          <el-input
            v-model="keyword"
            class="f-keyword"
            data-testid="filter-keyword"
            placeholder="搜索：姓名或内容，回车查询"
            clearable
            @keyup.enter="reload"
            @clear="reload"
          />
          <el-button data-testid="btn-reload" :loading="loading" @click="reload">刷新</el-button>
        </div>

        <el-alert
          v-if="loadError"
          class="notice"
          type="error"
          :closable="false"
          show-icon
          :title="`参会任务统计表加载失败：${loadError}`"
        >
          <div class="err-row">
            <span>接口暂不可用时可稍后重试；若刚部署新版本，请确认后端已启动。</span>
            <el-button link type="primary" @click="reload">点击重试</el-button>
          </div>
        </el-alert>

        <!-- 空状态 1：没有人员名单 -->
        <div v-else-if="!loading && !persons.length" class="empty-state" data-testid="empty-persons">
          <svg class="empty-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5">
            <circle cx="9" cy="8" r="3.2" />
            <path d="M3.5 19c0-3 2.5-5 5.5-5s5.5 2 5.5 5" stroke-linecap="round" />
            <path d="M17 8h4M19 6v4" stroke-linecap="round" />
            <path d="M16.5 19h5" stroke-linecap="round" />
          </svg>
          <div class="empty-text">先去人员名单里加人</div>
          <div class="empty-hint">没有名单就没法排表：点右上角「人员名单」把技术组的人加进来</div>
          <el-button type="primary" class="empty-btn" @click="openPersons">打开人员名单</el-button>
        </div>

        <!-- 空状态 2b：有名单、有筛选条件，但筛不出结果 -->
        <div v-else-if="!loading && !dates.length && filterActive" class="empty-state" data-testid="empty-filtered">
          <svg class="empty-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5">
            <circle cx="10.5" cy="10.5" r="6.2" />
            <path d="M15.2 15.2 20 20" stroke-linecap="round" />
          </svg>
          <div class="empty-text">没有符合条件的记录</div>
          <div class="empty-hint">换个关键字，或把筛选条件改回「全部」再看看</div>
          <el-button class="empty-btn" @click="resetFilters">清空筛选</el-button>
        </div>

        <!-- 空状态 2：有名单但没有记录 -->
        <div v-else-if="!loading && !dates.length" class="empty-state" data-testid="empty-records">
          <svg class="empty-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5">
            <rect x="3.2" y="4.8" width="17.6" height="15.4" rx="2.2" />
            <path d="M3.2 9.6h17.6M8.4 3.2v3.2M15.6 3.2v3.2" stroke-linecap="round" />
            <path d="M11.8 14.6h5.4M11.8 17.4h3.4" stroke-linecap="round" />
          </svg>
          <div class="empty-text">右上角点录入添加会议或任务</div>
          <div class="empty-hint">名单已就绪，还没有任何会议/任务记录</div>
          <el-button v-if="!readOnly" type="primary" class="empty-btn" @click="openCreate">+ 录入</el-button>
        </div>

        <!-- 主表：序号 + 姓名固定，其后每个日期一列（增补 v2 第 27.2 节：表头合并为一行） -->
        <div v-else v-loading="loading" class="table-wrap" data-testid="table-wrap">
          <table class="attend-table" data-testid="attend-table" :style="{ '--date-cols': dates.length }">
            <thead>
              <tr>
                <th class="c-seq" data-testid="th-seq">序号</th>
                <th class="c-name" data-testid="th-name">姓名</th>
                <th
                  v-for="d in dates"
                  :key="'h-' + d"
                  :class="['c-date', { weekend: isWeekend(d), today: d === TODAY }]"
                  data-testid="th-date"
                >
                  {{ dateHeader(d) }}
                </th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(p, pi) in persons" :key="p.id" :data-person="p.name">
                <td class="c-seq" data-testid="cell-seq">{{ pi + 1 }}</td>
                <td class="c-name" data-testid="cell-name">{{ p.name }}</td>
                <td
                  v-for="d in dates"
                  :key="p.id + '-' + d"
                  :class="['c-cell', cellClass(p.id, d)]"
                  :data-date="d"
                  :data-type="cellType(p.id, d)"
                  data-testid="cell"
                >
                  <template v-if="cellEntries(p.id, d).length">
                    <div
                      v-for="(e, i) in cellEntries(p.id, d)"
                      :key="e.id + '-' + i"
                      :class="['cell-item', cellEntries(p.id, d).length > 1 ? 'chip ' + e.type : '']"
                      :title="readOnly ? e.content : `${e.content}（${e.startDate} ~ ${e.endDate}）点一下可编辑`"
                      @click="!readOnly && openEdit(e)"
                    >
                      <div class="cell-line" data-testid="cell-entry">{{ e.text }}</div>
                      <!-- 第二行小字时间（27.2.6）：有才显示 -->
                      <div v-if="e.timeText" class="cell-time" data-testid="cell-time">{{ e.timeText }}</div>
                    </div>
                  </template>
                  <span v-else class="cell-dash">—</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>

        <div v-if="!loadError && dates.length" class="foot">
          <span class="muted">
            共 {{ persons.length }} 人 · {{ dates.length }} 天（{{ monthDay(dates[0]) }} 至
            {{ monthDay(dates[dates.length - 1]) }}）· {{ records.length }} 条记录
          </span>
          <span v-if="!readOnly" class="muted">点任意有色格子可编辑</span>
          <span v-else class="muted">访客账号为只读</span>
        </div>
      </el-card>
    </div>

    <!-- ——— 录入 / 编辑弹窗（26.5） ——— -->
    <el-dialog
      v-model="formVisible"
      :title="form.id ? '编辑会议/任务' : '录入会议/任务'"
      width="620px"
      class="attend-dialog"
      append-to-body
      @closed="resetForm"
    >
      <el-form label-width="108px" @submit.prevent>
        <el-form-item label="人员" required>
          <el-select v-model="form.personId" class="w-full" placeholder="请选择人员" data-testid="form-person">
            <el-option v-for="p in personOptions" :key="p.id" :label="p.name" :value="p.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="开始日期" required>
          <el-date-picker
            v-model="form.startDate"
            type="date"
            class="w-full dp-start"
            value-format="YYYY-MM-DD"
            format="YYYY-MM-DD"
            placeholder="选择开始日期"
            :clearable="false"
            data-testid="form-start"
            @change="onStartChange"
          />
        </el-form-item>
        <el-form-item label="结束日期" required>
          <el-date-picker
            v-model="form.endDate"
            type="date"
            class="w-full dp-end"
            value-format="YYYY-MM-DD"
            format="YYYY-MM-DD"
            placeholder="默认与开始日期相同"
            :clearable="false"
            data-testid="form-end"
          />
          <div v-if="dateError" class="form-error" data-testid="form-date-error">{{ dateError }}</div>
        </el-form-item>
        <el-form-item label="类型" required>
          <el-radio-group v-model="form.type" data-testid="form-type">
            <el-radio value="MEETING">会议</el-radio>
            <el-radio value="TASK">任务</el-radio>
          </el-radio-group>
        </el-form-item>
        <!-- 增补 v2 第 27.2.6 节：具体时间自由文本，可空；单元格显示为第二行小字 -->
        <el-form-item label="时间">
          <el-input
            v-model="form.timeText"
            maxlength="60"
            placeholder="如 09:00-11:30 或 全天"
            data-testid="form-time"
          />
        </el-form-item>
        <el-form-item label="内容" required>
          <el-input
            v-model="form.content"
            type="textarea"
            :rows="4"
            maxlength="500"
            show-word-limit
            placeholder="例如：战备值班会议 / 通信线路检修"
            data-testid="form-content"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button v-if="form.id" type="danger" plain :loading="deleting" @click="onDeleteRecord">删除</el-button>
        <el-button @click="formVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" data-testid="form-save" @click="onSubmit">保存</el-button>
      </template>
    </el-dialog>

    <!-- ——— 人员名单弹窗 ——— -->
    <el-dialog v-model="personsVisible" title="人员名单" width="560px" append-to-body>
      <div v-if="!readOnly" class="person-add">
        <el-input
          v-model="newPersonName"
          placeholder="输入姓名后点新增或按回车"
          maxlength="20"
          data-testid="person-input"
          @keyup.enter="onAddPerson"
        />
        <el-button type="primary" :loading="addingPerson" data-testid="person-add-btn" @click="onAddPerson">
          新增
        </el-button>
      </div>
      <div v-if="!persons.length" class="person-empty">
        <span class="muted">还没有人。名单只影响「可选的参会人」，删人不会删掉历史记录。</span>
      </div>
      <ul v-else class="person-list" data-testid="person-list">
        <li v-for="p in persons" :key="p.id" class="person-item">
          <span class="person-name">{{ p.name }}</span>
          <el-button v-if="!readOnly" link type="danger" data-testid="person-del" @click="onDeletePerson(p)">删除</el-button>
        </li>
      </ul>
      <template #footer>
        <el-button @click="personsVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </AppLayout>
</template>

<script setup>
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import AppLayout from '../components/AppLayout.vue'
import { attendApi } from '../api/index.js'
import { useAuthStore } from '../stores/auth.js'
import { envelopeFromBlob, filenameFromDisposition, saveBlob } from '../utils/download.js'
import { monthDay, todayYmd, weekdayCn } from '../utils/weekPlanDate.js'

const TODAY = todayYmd()

const auth = useAuthStore()
/** 增补 v2 第 33.2 节：访客只读（归属技术组的访客能看本表，但没有任何写按钮） */
const readOnly = computed(() => auth.isVisitor)

const loading = ref(false)
const exporting = ref(false)
const loadError = ref('')

const rangeFilter = ref('all')
const typeFilter = ref('all')
const keyword = ref('')

/** 增补 v2 第 27.2.5 节：日期范围。rangeTouched=false 时只做展示（默认 minDate~maxDate），不参与查询 */
/** §30.1 默认时间窗：今天前后各 7 天（共 15 天），且真实参与查询 */
function defaultRange() {
  const fmt = (d) => {
    const p = (n) => String(n).padStart(2, '0')
    return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
  }
  const now = new Date()
  const from = new Date(now); from.setDate(now.getDate() - 7)
  const to = new Date(now); to.setDate(now.getDate() + 7)
  return [fmt(from), fmt(to)]
}

const dateRange = ref(defaultRange())
// 默认窗就是要生效的查询条件，所以初始即视为"用户已选择"；清空选择器才回到全量
const rangeTouched = ref(true)

const persons = ref([])
const dates = ref([])
const records = ref([])
const minDate = ref('')
const maxDate = ref('')
/** personId → { 'yyyy-MM-dd' → [entry...] } */
const grid = ref({})

const formVisible = ref(false)
const saving = ref(false)
const deleting = ref(false)
const form = reactive({
  id: null,
  personId: null,
  startDate: '',
  endDate: '',
  type: 'MEETING',
  content: '',
  // 增补 v2 第 27.2.6 节：自由文本时间，可空
  timeText: ''
})

const personsVisible = ref(false)
const newPersonName = ref('')
const addingPerson = ref(false)

const dateError = computed(() => {
  if (!form.startDate || !form.endDate) return ''
  return form.endDate < form.startDate ? '结束日期不能早于开始日期' : ''
})

/** 编辑历史记录时，人员可能已被名单删除：补一个只读选项，避免下拉变成空白 */
const personOptions = computed(() => {
  const list = persons.value.slice()
  const pid = form.personId
  if (pid && !list.some((p) => p.id === pid)) {
    list.push({ id: pid, name: editingPersonName.value || '（已从名单删除）' })
  }
  return list
})
const editingPersonName = ref('')

/** 是否有筛选条件在生效（决定「无结果」用哪条空状态提示） */
const filterActive = computed(
  () => rangeFilter.value !== 'all' || typeFilter.value !== 'all' || !!keyword.value.trim()
)

function resetFilters() {
  rangeFilter.value = 'all'
  typeFilter.value = 'all'
  keyword.value = ''
  rangeTouched.value = false
  load()
}

function isWeekend(d) {
  return weekdayCn(d) === '周六' || weekdayCn(d) === '周日'
}

/** 表头单行文本：`11月10日 周二`（增补 v2 第 27.2.3 节） */
function dateHeader(d) {
  return `${monthDay(d)} ${weekdayCn(d)}`
}

function cellEntries(personId, d) {
  const byDate = grid.value[personId]
  return (byDate && byDate[d]) || []
}

/** 一个格子里只有一种类型时才整格上色；混合类型退回中性底、条目自己带色 */
function cellType(personId, d) {
  const list = cellEntries(personId, d)
  if (!list.length) return ''
  const first = list[0].type
  return list.every((e) => e.type === first) ? first : 'MIXED'
}

function cellClass(personId, d) {
  const t = cellType(personId, d)
  if (!t || t === 'MIXED') return ''
  return t === 'MEETING' ? 'is-meeting' : 'is-task'
}

function buildGrid(list) {
  const g = {}
  list.forEach((r) => {
    const byDate = g[r.personId] || (g[r.personId] = {})
    const start = r.startDate
    const end = r.endDate || r.startDate
    const days = dates.value.filter((d) => d >= start && d <= end)
    days.forEach((d) => {
      const arr = byDate[d] || (byDate[d] = [])
      arr.push({
        ...r,
        // 跨多天：首日写内容，中间与末日写「（续）」，颜色一致（26.4）
        text: d === start ? r.content : '（续）',
        content: r.content,
        // 27.2.6：时间小字只跟首日那格一起显示，续接格不重复显示时间
        timeText: d === start ? String(r.timeText || '').trim() : ''
      })
    })
  })
  grid.value = g
}

function queryParams() {
  const p = {
    type: typeFilter.value === 'all' ? '' : typeFilter.value,
    keyword: keyword.value.trim(),
    onlyWithRecords: rangeFilter.value === 'onlyWithRecords' ? 'true' : ''
  }
  // 只有用户手动选过范围才带 from/to；清空（或没动过）＝全量
  const r = dateRange.value
  if (rangeTouched.value && Array.isArray(r) && r.length === 2 && r[0] && r[1]) {
    p.from = r[0]
    p.to = r[1]
  }
  return p
}

/**
 * 日期范围变更（27.2.5）：重查；清空后回到全量。
 * 用 watch 而不是组件 @change —— daterange 的 change 在「只改一半/点清空图标」等路径上不可靠，
 * 而 watch 覆盖所有改法；程序化回填默认范围时用 syncingRange 跳过，避免自激重查。
 */
let syncingRange = false

function onRangeChange(v) {
  const ok = Array.isArray(v) && v.length === 2 && !!v[0] && !!v[1]
  if (ok === rangeTouched.value) return
  rangeTouched.value = ok
  reload()
}

watch(dateRange, (v) => {
  if (syncingRange) return
  onRangeChange(v)
})

function is403(e) {
  return !!e && (e.code === 403 || e.status === 403)
}

async function load() {
  loading.value = true
  loadError.value = ''
  try {
    const data = await attendApi.records(queryParams())
    persons.value = Array.isArray(data?.persons) ? data.persons : []
    records.value = Array.isArray(data?.records) ? data.records : []
    minDate.value = data?.minDate || ''
    maxDate.value = data?.maxDate || ''
    let ds = Array.isArray(data?.dates) ? data.dates.slice() : []
    // 后端没给 dates 时的兜底：按记录的首末日逐日补齐（契约里 dates 是权威值，正常走不到这里）
    if (!ds.length && records.value.length) {
      const all = records.value.flatMap((r) => [r.startDate, r.endDate || r.startDate]).sort()
      ds = eachDay(all[0], all[all.length - 1])
      minDate.value = minDate.value || all[0]
      maxDate.value = maxDate.value || all[all.length - 1]
    }
    dates.value = ds
    syncRangeDisplay()
    buildGrid(records.value)
  } catch (e) {
    persons.value = []
    dates.value = []
    records.value = []
    grid.value = {}
    loadError.value = is403(e) ? '当前账号没有参会任务统计表的权限（仅技术组可用）' : e?.message || '未知错误'
  } finally {
    loading.value = false
  }
}

/**
 * 日期范围输入框的默认值＝接口给的 minDate~maxDate（27.2.5）。
 * 用户手动改过（rangeTouched）就不再覆盖，否则每查一次都被弹回全量范围。
 */
function syncRangeDisplay() {
  if (rangeTouched.value) return
  const from = minDate.value || dates.value[0] || ''
  const to = maxDate.value || dates.value[dates.value.length - 1] || ''
  syncingRange = true
  dateRange.value = from && to ? [from, to] : null
  nextTick(() => {
    syncingRange = false
  })
}

function eachDay(from, to) {  const out = []
  let cur = from
  let guard = 0
  while (cur && cur <= to && guard < 400) {
    out.push(cur)
    const [y, m, d] = cur.split('-').map(Number)
    const dt = new Date(Date.UTC(y, m - 1, d) + 86400000)
    cur = `${dt.getUTCFullYear()}-${String(dt.getUTCMonth() + 1).padStart(2, '0')}-${String(dt.getUTCDate()).padStart(2, '0')}`
    guard += 1
  }
  return out
}

function reload() {
  load()
}

function resetForm() {
  form.id = null
  form.personId = null
  form.startDate = TODAY
  form.endDate = TODAY
  form.type = 'MEETING'
  form.content = ''
  form.timeText = ''
  editingPersonName.value = ''
}

function openCreate() {
  resetForm()
  if (persons.value.length === 1) form.personId = persons.value[0].id
  formVisible.value = true
}

function openEdit(entry) {
  resetForm()
  form.id = entry.id
  form.personId = entry.personId
  form.startDate = entry.startDate
  form.endDate = entry.endDate || entry.startDate
  form.type = entry.type
  form.content = entry.content || ''
  form.timeText = String(entry.timeText || '')
  editingPersonName.value = entry.personName || ''
  formVisible.value = true
}

/** 结束日期默认跟开始日期走；用户手动改过就更晚的才保留 */
function onStartChange(v) {
  if (!form.endDate || form.endDate < v) form.endDate = v
}

async function onSubmit() {
  if (saving.value) return
  if (!form.personId) return ElMessage.warning('请选择人员')
  if (!form.startDate) return ElMessage.warning('请选择开始日期')
  if (!form.endDate) return ElMessage.warning('请选择结束日期')
  if (dateError.value) return ElMessage.error(dateError.value)
  const content = String(form.content || '').trim()
  if (!content) return ElMessage.warning('请填写内容')
  const payload = {
    personId: form.personId,
    startDate: form.startDate,
    endDate: form.endDate,
    type: form.type,
    content,
    // 可空；后端未部署该字段时会被忽略，不影响保存
    timeText: String(form.timeText || '').trim()
  }
  saving.value = true
  try {
    if (form.id) await attendApi.updateRecord(form.id, payload)
    else await attendApi.createRecord(payload)
    ElMessage.success(form.id ? '已保存修改' : '已录入')
    formVisible.value = false
    await load()
  } catch (e) {
    ElMessage.error(friendly(e, '保存失败'))
  } finally {
    saving.value = false
  }
}

async function onDeleteRecord() {
  if (deleting.value || !form.id) return
  try {
    await ElMessageBox.confirm('删除后不可恢复（本表不进回收站），确定删除这条记录？', '删除确认', {
      confirmButtonText: '确定删除',
      cancelButtonText: '取消',
      type: 'warning'
    })
  } catch (e) {
    return
  }
  deleting.value = true
  try {
    await attendApi.removeRecord(form.id)
    ElMessage.success('已删除')
    formVisible.value = false
    await load()
  } catch (e) {
    ElMessage.error(friendly(e, '删除失败'))
  } finally {
    deleting.value = false
  }
}

async function openPersons() {
  personsVisible.value = true
  newPersonName.value = ''
  if (!persons.value.length) await load()
}

async function onAddPerson() {
  const name = newPersonName.value.trim()
  if (!name) return ElMessage.warning('请输入姓名')
  if (persons.value.some((p) => p.name === name)) return ElMessage.warning('名单里已有同名人员')
  addingPerson.value = true
  try {
    await attendApi.addPerson(name)
    newPersonName.value = ''
    ElMessage.success(`已添加 ${name}`)
    await load()
  } catch (e) {
    ElMessage.error(e?.code === 409 ? `名单里已有「${name}」` : friendly(e, '添加失败'))
  } finally {
    addingPerson.value = false
  }
}

async function onDeletePerson(p) {
  try {
    await ElMessageBox.confirm(
      `确定从名单里删除「${p.name}」？已录入的历史记录会保留（仍显示 ${p.name}）。`,
      '删除人员',
      { confirmButtonText: '确定删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch (e) {
    return
  }
  try {
    await attendApi.removePerson(p.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    ElMessage.error(friendly(e, '删除失败'))
  }
}

/**
 * GET /api/attend/export（26.6）：带当前筛选，走 blob，
 * 文件名取 Content-Disposition 的 filename*=UTF-8''；接口没上线时只提示，不白屏。
 */
async function onExport() {
  if (exporting.value) return
  if (!dates.value.length) {
    ElMessage.warning('当前没有可导出的数据')
    return
  }
  exporting.value = true
  try {
    const res = await attendApi.export(queryParams())
    const blob = res?.data
    if (!blob || typeof blob.size !== 'number') throw new Error('后端未返回文件内容')
    const envelope = await envelopeFromBlob(blob)
    if (envelope) {
      if (envelope.code === 403) throw Object.assign(new Error('当前账号没有导出权限'), { code: 403 })
      if (envelope.code === 404) throw Object.assign(new Error('后端尚未部署导出接口'), { code: 404 })
      throw Object.assign(new Error(envelope.message || '导出失败'), { code: envelope.code })
    }
    if (!blob.size) throw new Error('导出文件为空，请稍后重试')
    const headers = res?.headers || {}
    const disposition = headers['content-disposition'] || headers['Content-Disposition'] || ''
    const fallback = `参会任务统计表-${minDate.value || dates.value[0]}-${maxDate.value || dates.value[dates.value.length - 1]}.xlsx`
    const filename = filenameFromDisposition(disposition, fallback)
    saveBlob(blob, filename)
    ElMessage.success(`已开始下载 ${filename}`)
  } catch (e) {
    const msg = is403(e) ? '当前账号没有导出权限' : e?.message || '导出失败'
    ElMessage.error(
      e?.status === 404 || e?.code === 404 ? '导出接口暂不可用（后端可能尚未部署），请稍后重试' : `导出失败：${msg}`
    )
  } finally {
    exporting.value = false
  }
}

function friendly(e, fallback) {
  if (is403(e)) return '当前账号没有参会任务统计表的权限（仅技术组可用）'
  return `${fallback}：${e?.message || '未知错误'}`
}

onMounted(load)
</script>

<style scoped>
.card {
  border-radius: var(--card-radius);
  border: 1px solid #e8ecf1;
}

.bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}

.bar-left {
  display: flex;
  align-items: baseline;
  gap: 12px;
  min-width: 0;
}

.bar-right {
  display: flex;
  align-items: center;
  gap: 10px;
}

.filters {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin: 14px 0 12px;
}

.f-select {
  width: 250px;
}

/* 右上日期范围选择器（27.2.5） */
.dp-range {
  width: 260px;
  flex: 0 0 auto;
}

.f-keyword {
  width: 320px;
}

.notice {
  margin-top: 12px;
}

.err-row {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 16px;
}

.empty-btn {
  margin-top: 16px;
}

/* 表格容器：日期多时只在卡片内部横向滚动，整页不出现横向滚动条（11.2） */
.table-wrap {
  width: 100%;
  box-sizing: border-box;
  max-height: 68vh;
  overflow: auto;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
}

.attend-table {
  border-collapse: separate;
  border-spacing: 0;
  /* 序号 64 + 姓名 110 + 每天 96；日期列不写死宽度，多余的宽度由它们均分，
     日期很多时表格超出容器、只在 .table-wrap 内部横向滚动（27.2.1/27.2.2 的定宽不被拉伸） */
  width: max(100%, calc(174px + var(--date-cols, 0) * 96px));
  table-layout: fixed;
}

/* 最后一列不再画右框：少这 1~2px 就不会给外层滚动容器拉出一条假的横向滚动条 */
.attend-table th:last-child,
.attend-table td:last-child {
  border-right: none;
}

.attend-table th,
.attend-table td {
  /* 固定列宽按「含内边距」算，否则 64/110 会被 padding 撑大 16px */
  box-sizing: border-box;
  border-right: 1px solid #e7ecf2;
  border-bottom: 1px solid #e7ecf2;
  padding: 10px 8px;
  font-size: 20px;
  line-height: 1.6;
  vertical-align: middle;
}

/* 数据行最小高 68px、内容垂直居中（增补 v2 第 27.2.4 节） */
.attend-table tbody td {
  height: 68px;
  vertical-align: middle;
}

/* 表头统一 17px（第 11 节表头字号），且只有一行 */
.attend-table thead th {
  font-size: 17px;
  height: 48px;
}

/* 首列「序号」（增补 v2 第 27.2.1 节）：64px、居中，和姓名一起固定在左侧 */
.attend-table .c-seq {
  position: sticky;
  left: 0;
  z-index: 3;
  width: 64px;
  min-width: 64px;
  max-width: 64px;
  background: #f2f4f7;
  text-align: center;
  color: #4e5969;
  font-variant-numeric: tabular-nums;
}

/* 第二列「姓名」固定（27.2.2：定宽收窄到 110px），横向滚动时不跟着走 */
.attend-table .c-name {
  position: sticky;
  left: 64px;
  z-index: 3;
  width: 110px;
  min-width: 110px;
  max-width: 110px;
  background: #f2f4f7;
  text-align: center;
  font-weight: 700;
  color: #1f2329;
  box-shadow: 2px 0 0 0 #e2e8f0;
}

.attend-table thead th {
  position: sticky;
  top: 0;
  z-index: 2;
  background: #f2f4f7;
  font-weight: 700;
  white-space: nowrap;
  text-align: center;
  color: #1f2329;
}

.attend-table thead tr:nth-child(1) th {
  z-index: 2;
  top: 0;
  height: 42px;
}

/* 表头左上角的「序号」「姓名」要同时吃住两个方向的 sticky */
.attend-table thead th.c-seq {
  z-index: 4;
  top: 0;
  left: 0;
}

.attend-table thead th.c-name {
  z-index: 4;
  top: 0;
  left: 64px;
}

/* 日期列表头：单行 `11月10日 周二`，17px（27.2.3） */
.attend-table .c-date {
  font-size: 17px;
  font-variant-numeric: tabular-nums;
}

.attend-table thead th.weekend {
  background: #eaeef3;
  color: #4d5866;
}

.attend-table thead th.today {
  background: #e3edf8;
  color: #1f4e79;
}

.attend-table td.c-cell {
  text-align: center;
  color: #9aa3af;
}

/* 会议 = 蓝底蓝字；任务 = 橙底橙字（26.4） */
.attend-table td.is-meeting {
  background: #e8f1fb;
  color: #1f4e79;
}

.attend-table td.is-task {
  background: #fff3e6;
  color: #c25e00;
}

/* 一个格子里的一个事件块：第一行内容 + 第二行时间小字，整块可点（27.2.6） */
.cell-item {
  cursor: pointer;
}

.cell-line {
  font-size: 20px;
  font-weight: 600;
  line-height: 1.55;
  white-space: pre-wrap;
  word-break: break-word;
}

/* 增补 v2 第 20 节「永不截断」：这里原本有 4 行 line-clamp，已删除 */
.cell-item:hover .cell-line {
  text-decoration: underline;
}

/* 第二行时间小字：16px 灰色（≥15px，符合第 11 节） */
.cell-time {
  font-size: 16px;
  font-weight: 400;
  line-height: 1.5;
  color: #8a94a6;
  font-variant-numeric: tabular-nums;
  white-space: pre-wrap;
  word-break: break-word;
}

/* 同一格里有多个事件时，条目自带底色，才分得清会议/任务 */
.cell-item.chip {
  border-radius: 6px;
  padding: 2px 6px;
  margin: 3px 0;
}

.cell-item.chip .cell-line {
  font-size: 16px;
}

.cell-item.chip .cell-time {
  font-size: 16px;
}

.cell-item.chip.MEETING {
  background: #e8f1fb;
  color: #1f4e79;
}

.cell-item.chip.TASK {
  background: #fff3e6;
  color: #c25e00;
}

/* 合色块里时间小字仍是灰色，只是略淡 */
.cell-item.chip .cell-time {
  opacity: 0.9;
}

.cell-dash {
  color: #c9d2dc;
}

.foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 10px;
  flex-wrap: wrap;
}

.w-full {
  width: 100%;
}

.form-error {
  color: #d93026;
  font-size: 16px;
  line-height: 1.6;
  margin-top: 4px;
}

.person-add {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 14px;
}

.person-empty {
  padding: 10px 0 14px;
}

.person-list {
  list-style: none;
  margin: 0;
  padding: 0;
  max-height: 46vh;
  overflow: auto;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
}

.person-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 14px;
  border-bottom: 1px solid #eef2f7;
  font-size: 19px;
}

.person-item:last-child {
  border-bottom: none;
}

.person-item:nth-child(even) {
  background: #fafbfc;
}

.person-name {
  font-weight: 600;
  color: #1f2329;
}
</style>
