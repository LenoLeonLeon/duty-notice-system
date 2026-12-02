<template>
  <!-- 增补 v2 第 32.3 节：经常性工作（通知页「经常性工作」Tab 内的列表，不是通知表格） -->
  <div class="routine" data-testid="routine-panel">
    <div class="rt-bar">
      <span class="rt-count">
        共 {{ rows.length }} 条<template v-if="notifyingCount">，其中 <b>{{ notifyingCount }}</b> 条已到提示</template>
      </span>
      <span class="rt-tip">
        提示中的条目置顶并整行标黄；点「完成本期」即记入完成记录并自动指向下一周期
      </span>
      <div class="rt-actions">
        <!-- 契约 §49.4：默认不显示已停用；勾选后列全部（含停用行） -->
        <el-checkbox v-model="showDisabled" data-testid="rt-show-disabled" @change="load"
          >显示已停用</el-checkbox
        >
        <el-button :loading="loading" @click="load">刷新</el-button>
        <el-button v-if="canManage" type="primary" data-testid="routine-add" @click="openCreate">+ 新增</el-button>
      </div>
    </div>

    <div v-if="errorMsg" class="rt-error" data-testid="routine-error">{{ errorMsg }}</div>

    <div v-if="!rows.length && !loading" class="rt-empty">
      <svg class="rt-empty-icon" viewBox="0 0 64 64" fill="none" aria-hidden="true">
        <rect x="10" y="12" width="44" height="40" rx="5" stroke="currentColor" stroke-width="2.6" />
        <path d="M10 24h44" stroke="currentColor" stroke-width="2.6" />
        <path d="M20 34h10M20 42h18" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" />
        <circle cx="45" cy="34" r="3" fill="currentColor" />
      </svg>
      <div class="rt-empty-text">暂无经常性工作</div>
      <div class="rt-empty-hint">
        {{ canManage ? '点右上角「+ 新增」建立每日 / 每周 / 每月等经常性事项' : '上级尚未给本单位下达经常性工作' }}
      </div>
    </div>

    <div v-else class="rt-list" :class="{ 'has-ops': showOps }">
      <div class="rt-head">
        <span>标题</span>
        <span>周期</span>
        <span>约定时间</span>
        <span>状态</span>
        <span v-if="showOps">操作</span>
      </div>

      <div
        v-for="row in sortedRows"
        :key="row.id"
        :class="[
          'rt-row',
          { 'is-notify': isNotifying(row), 'is-done': row.done, 'is-disabled': isDisabled(row) }
        ]"
        :data-id="row.id"
        @dblclick="canManage && openEdit(row)"
      >
        <div class="rt-title">
          <span v-if="isNotifying(row)" class="rt-flag">提示中</span>
          <span class="rt-title-text">{{ row.title || '（无标题）' }}</span>
        </div>
        <div class="rt-cycle">{{ cycleText(row) }}</div>
        <!-- 契约 §48.5 / §49.3：约定时间 = 规则文案 + 时间；有解析日期时下方小字「下次：…」 -->
        <div class="rt-due">
          <div class="rt-due-main" :data-testid="'rt-due-' + row.id">{{ dueText(row) }}</div>
          <div v-if="resolvedText(row)" class="rt-due-sub" :data-testid="'rt-due-sub-' + row.id">
            下次：{{ resolvedText(row) }}
          </div>
        </div>
        <div class="rt-state" :class="stateClass(row)" :data-testid="'rt-state-' + row.id">
          {{ stateText(row) }}
        </div>
        <div v-if="showOps" class="rt-ops">
          <el-button
            v-if="canDone && canComplete(row)"
            class="rt-op-primary"
            type="success"
            size="small"
            :loading="doneBusy === row.id"
            :data-testid="'routine-done-' + row.id"
            @click="markDone(row)"
            >完成本期</el-button
          >
          <!-- 契约 §49.4：中心/管理员可停用（替代原「完成即结束」），停用后不再提示 -->
          <el-button
            v-if="canManage"
            link
            :type="isDisabled(row) ? 'primary' : 'warning'"
            :loading="enabledBusy === row.id"
            :data-testid="'routine-toggle-' + row.id"
            @click="toggleEnabled(row)"
            >{{ isDisabled(row) ? '启用' : '停用' }}</el-button
          >
          <!-- 契约 §49.3：完成历史（最近 5 条） -->
          <el-button link type="primary" :data-testid="'routine-logs-' + row.id" @click="openLogs(row)"
            >历史</el-button
          >
          <el-button v-if="canManage" link type="primary" @click="openEdit(row)">编辑</el-button>
          <el-button v-if="canManage" link type="danger" @click="removeRow(row)">删除</el-button>
        </div>
      </div>
    </div>

    <RoutineTaskLogsDialog v-model="logsVisible" :task="logsTask" />

    <!-- 新增 / 编辑（中心、管理员） -->
    <el-dialog
      v-model="dialogVisible"
      :title="form.id ? '编辑经常性工作' : '新增经常性工作'"
      width="640px"
      append-to-body
      destroy-on-close
    >
      <el-form label-width="104px" label-position="right" class="rt-form">
        <el-form-item v-if="needOrgPick" label="接收单位" required>
          <el-select v-model="form.orgId" class="w-full" placeholder="选择接收单位">
            <el-option v-for="o in orgs" :key="o.id" :label="o.name" :value="o.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="标题" required>
          <el-input v-model="form.title" maxlength="120" show-word-limit placeholder="如：每周一报送值班表" />
        </el-form-item>
        <el-form-item label="周期" required>
          <el-select v-model="form.cycle" data-testid="rt-cycle" class="w-full" @change="onCycleChange">
            <el-option v-for="o in CYCLE_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="isDaily" label="每日时段" required>
          <el-radio-group v-model="form.period" data-testid="rt-period">
            <el-radio-button value="AM">上午</el-radio-button>
            <el-radio-button value="PM">下午</el-radio-button>
            <el-radio-button value="EVENING">晚上</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <!-- 契约 §48.4：非 DAILY 周期用「规则下拉 + 时间」表达，日期日历不再出现 -->
        <el-form-item v-else :label="ruleLabel" required>
          <el-select v-model="form.dueRule" data-testid="rt-rule" class="w-full" placeholder="选择规则">
            <el-option v-for="o in ruleOptions" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="isDaily" label="约定日期" required>
          <el-date-picker
            v-model="form.dueDate"
            type="date"
            value-format="YYYY-MM-DD"
            format="YYYY-MM-DD"
            placeholder="选择日期"
            class="w-full"
          />
        </el-form-item>
        <el-form-item label="约定时间" :required="!isDaily">
          <el-time-picker
            v-model="form.dueTime"
            value-format="HH:mm"
            format="HH:mm"
            placeholder="选择时间"
            class="w-full"
          />
        </el-form-item>
        <el-form-item label="内容">
          <el-input v-model="form.content" type="textarea" :rows="4" placeholder="可选：具体内容 / 要求" />
        </el-form-item>
      </el-form>
      <div class="rt-hint" data-testid="rt-hint">{{ HINT_TEXT }}</div>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { routineTaskApi, orgApi } from '../api/index.js'
import { useAuthStore } from '../stores/auth.js'
import RoutineTaskLogsDialog from './RoutineTaskLogsDialog.vue'
import {
  buildRoutinePayload,
  dueLabelOf,
  needsRule,
  normalizeDate,
  normalizeTime,
  resolveNextDate,
  formatDate,
  resolvedDateOf,
  ruleFieldLabel,
  ruleIsValid,
  ruleOptionsOf
} from '../utils/routineRule.js'

const auth = useAuthStore()

/** 周期 → 中文（契约 32.3 表格） */
const CYCLE_TEXT = {
  DAILY: '每日',
  WEEKLY: '每周',
  MONTHLY: '每月',
  QUARTERLY: '每季度',
  HALFYEARLY: '每半年',
  YEARLY: '每年'
}
const PERIOD_TEXT = { AM: '上午', PM: '下午', EVENING: '晚上' }
const CYCLE_OPTIONS = Object.entries(CYCLE_TEXT).map(([value, label]) => ({ value, label }))

/** 契约 §48.4：弹窗底部灰色说明 */
const HINT_TEXT =
  '系统按今天自动算下一次日期，到期前 N 天提醒（每周提前 1 天、每月提前 3 天、季度及以上提前 7 天）'

/** 提前提示量（天）：契约 32.3。后端已算好 notifyAt 时以布尔标记为准，这里只是兜底 */
const AHEAD_DAYS = { DAILY: 0, WEEKLY: 1, MONTHLY: 3, QUARTERLY: 7, HALFYEARLY: 7, YEARLY: 7 }
/** 后端标记「提示中」可能用的字段名，任一是布尔就采信 */
const NOTIFY_FLAGS = ['notifying', 'highlight', 'notify', 'isDue', 'pending', 'dueNow']

const rows = ref([])
const loading = ref(false)
const errorMsg = ref('')
const doneBusy = ref(null)
const enabledBusy = ref(null)
/** 契约 §49.4：默认只列启用的；勾选后带上停用行 */
const showDisabled = ref(false)

const logsVisible = ref(false)
const logsTask = ref(null)

const dialogVisible = ref(false)
const submitting = ref(false)
/** 后端 POST/PUT 的接收单位字段叫 orgId（单数）：中心/管理员录入时必须给 */
const orgs = ref([])
const form = ref({
  id: null,
  orgId: null,
  title: '',
  cycle: 'DAILY',
  period: 'AM',
  dueRule: '',
  dueDate: '',
  dueTime: '',
  content: ''
})

/** 中心/管理员：可新增、编辑、删除（契约 32.3 权限） */
const canManage = computed(() => auth.role === 'ADMIN' || auth.role === 'HQ')
/** 部门/技术组：只能点「已完成」；访客只读，没有任何按钮 */
const canDone = computed(() => ['ADMIN', 'HQ', 'DEPT'].includes(auth.role))
const showOps = computed(() => canManage.value || canDone.value)
/** 管理员没有本单位，必须显式选接收单位；中心/部门默认本单位，可改可不改 */
const needOrgPick = computed(() => canManage.value && orgs.value.length > 0)

/** 契约 §48.4：DAILY 才有时段与日历，其它周期换成规则下拉 */
const isDaily = computed(() => String(form.value.cycle || 'DAILY').toUpperCase() === 'DAILY')
const ruleOptions = computed(() => ruleOptionsOf(form.value.cycle))
const ruleLabel = computed(() => ruleFieldLabel(form.value.cycle))

function pick(src, ...keys) {
  for (const k of keys) {
    const v = src ? src[k] : undefined
    if (v !== undefined && v !== null && v !== '') return v
  }
  return ''
}

function dueDateOf(row) {
  // 新记录（只有规则）没有 dueDate，后端的解析日期就是它的「约定日期」：提示量与排序都按它算
  return (
    normalizeDate(pick(row, 'dueDate', 'due_date')) ||
    normalizeDate(pick(row, 'dueDateResolved', 'due_date_resolved'))
  )
}
function dueTimeOf(row) {
  return normalizeTime(pick(row, 'dueTime', 'due_time'))
}

/** 约定时间 → 毫秒时间戳（本地时区）；解析不出来返回 null */
function dueMoment(row) {
  const d = dueDateOf(row)
  if (!d) return null
  const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(d)
  if (!m) return null
  const t = dueTimeOf(row)
  const tm = /^(\d{2}):(\d{2})/.exec(t)
  const y = Number(m[1])
  const mo = Number(m[2]) - 1
  const da = Number(m[3])
  const hh = tm ? Number(tm[1]) : 0
  const mi = tm ? Number(tm[2]) : 0
  return new Date(y, mo, da, hh, mi, 0, 0).getTime()
}

function notifyAtOf(row) {
  const raw = pick(row, 'notifyAt', 'notify_at')
  if (raw) {
    const ms = typeof raw === 'number' ? raw : Date.parse(String(raw).replace(' ', 'T'))
    if (Number.isFinite(ms)) return ms
  }
  const due = dueMoment(row)
  if (due === null) return null
  const ahead = AHEAD_DAYS[String(row.cycle || '').toUpperCase()] ?? 0
  return due - ahead * 86400000
}

/**
 * 是否「提示中」：契约要求后端算，前端只渲染。
 * 后端给了布尔标记就用；没给（或接口未就绪）时按提前量在本地兜底算，
 * 保证「置顶 + 标黄」这套 UI 在后端字段命名不同/缺失时依然正确。
 * 契约 §49.4：停用的不参与提示。
 */
function isNotifying(row) {
  if (!row || row.done || isDisabled(row)) return false
  for (const k of NOTIFY_FLAGS) {
    if (typeof row[k] === 'boolean') return row[k]
  }
  const at = notifyAtOf(row)
  if (at === null) return false
  return Date.now() >= at
}

/** 契约 §49.4：enabled=0（后端可能给布尔或 0/1；缺省视为启用） */
function isDisabled(row) {
  if (!row) return false
  const v = row.enabled != null ? row.enabled : row.isEnabled
  if (v === undefined || v === null) return false
  if (typeof v === 'boolean') return !v
  return String(v) === '0' || String(v).toLowerCase() === 'false'
}

/** 本周期是否已完成（§49.3）：后端 doneThisCycle 优先，缺失时用「有 lastDoneAt 且不在提示态」兜底 */
function doneThisCycle(row) {
  if (!row || isDisabled(row)) return false
  if (typeof row.doneThisCycle === 'boolean') return row.doneThisCycle
  return !!lastDoneOf(row) && !isNotifying(row)
}

function lastDoneOf(row) {
  const raw = pick(row, 'lastDoneAt', 'last_done_at')
  return normalizeDate(raw)
}

/** 'yyyy-MM-dd' → 'MM-DD'（契约 §49.3 的「本周期已完成（11-11）」） */
function monthDay(date) {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(String(date || ''))
  return m ? `${m[2]}-${m[3]}` : ''
}

/** 完成本期按钮是否可点：停用 / 旧 done=1 / 本周期已完成 都不再显示 */
function canComplete(row) {
  return !isDisabled(row) && !row.done && !doneThisCycle(row)
}

const sortedRows = computed(() => {
  // 契约：notifyAt asc；提示中的必须排最前，停用行不排最前（§49.4 不参与提示）
  return rows.value
    .map((row, index) => ({ row, index }))
    .sort((a, b) => {
      const da = isDisabled(a.row)
      const db = isDisabled(b.row)
      if (da !== db) return da ? 1 : -1
      const na = isNotifying(a.row)
      const nb = isNotifying(b.row)
      if (na !== nb) return na ? -1 : 1
      if (!!a.row.done !== !!b.row.done) return a.row.done ? 1 : -1
      const ta = notifyAtOf(a.row)
      const tb = notifyAtOf(b.row)
      if (ta !== null && tb !== null && ta !== tb) return ta - tb
      if (ta !== null && tb === null) return -1
      if (ta === null && tb !== null) return 1
      return a.index - b.index
    })
    .map((x) => x.row)
})


const notifyingCount = computed(() => rows.value.filter((r) => isNotifying(r)).length)

function cycleText(row) {
  const cycle = String(row.cycle || '').toUpperCase()
  // 后端会带 cycleText/periodText（如「每周」「上午」），有就用后端的，保证口径一致
  const base = row.cycleText || CYCLE_TEXT[cycle] || cycle || '—'
  const period = row.periodText || PERIOD_TEXT[row.period] || PERIOD_TEXT.AM
  if (cycle === 'DAILY') return `每日·${period}`
  return base
}

function dueText(row) {
  return dueLabelOf(row)
}

/** 小字「下次：yyyy-MM-dd」：后端 dueDateResolved 优先，缺失时按规则本地兜底 */
function resolvedText(row) {
  return resolvedDateOf(row)
}

/**
 * 契约 §49.3 状态列：
 *   停用 → 「已停用」；旧 done=1 → 「已完成」；
 *   有 lastDoneAt 且不在提示态 → 「本周期已完成（11-11）」（不再标黄、不消失）；
 *   正常 → 「待完成」/「待完成 · 提示中」
 */
function stateText(row) {
  if (isDisabled(row)) return '已停用'
  if (row.done) return '已完成'
  if (doneThisCycle(row)) {
    const md = monthDay(lastDoneOf(row))
    return md ? `本周期已完成（${md}）` : '本周期已完成'
  }
  return isNotifying(row) ? '待完成 · 提示中' : '待完成'
}
function stateClass(row) {
  if (isDisabled(row)) return 'st-off'
  if (row.done) return 'st-done'
  if (doneThisCycle(row)) return 'st-cycle-done'
  return isNotifying(row) ? 'st-notify' : 'st-todo'
}

function normalize(list) {
  const arr = Array.isArray(list) ? list : list && Array.isArray(list.items) ? list.items : []
  return arr.filter((r) => r && typeof r === 'object')
}

async function load() {
  loading.value = true
  errorMsg.value = ''
  try {
    // §49.4：默认只要启用的；勾选「显示已停用」才让后端把停用行一起带回来
    rows.value = normalize(await routineTaskApi.list({ tab: 'all', enabled: showDisabled.value ? 'all' : '1' }))
  } catch (e) {
    rows.value = []
    const msg = (e && e.message) || '未知错误'
    errorMsg.value = /404/.test(msg)
      ? '经常性工作接口尚未就绪（后端 /api/routine-tasks 未部署），列表暂为空'
      : `加载经常性工作失败：${msg}`
  } finally {
    loading.value = false
  }
}


/**
 * 契约 §48.4：周期切换时清空不相关字段——
 * 换周期后旧规则在新周期里没有意义（W3 不能用在 MONTHLY），日历也只属于 DAILY。
 */
function onCycleChange(v) {
  const cycle = String(v || 'DAILY').toUpperCase()
  if (needsRule(cycle)) {
    form.value.dueRule = ''
    form.value.period = ''
    form.value.dueDate = ''
  } else {
    form.value.dueRule = ''
    form.value.period = form.value.period || 'AM'
  }
}

function openCreate() {
  form.value = {
    id: null,
    orgId: auth.orgId || (orgs.value[0] ? orgs.value[0].id : null),
    title: '',
    cycle: 'DAILY',
    period: 'AM',
    dueRule: '',
    dueDate: '',
    dueTime: '',
    content: ''
  }
  dialogVisible.value = true
}

function openEdit(row) {
  const cycle = String(row.cycle || 'DAILY').toUpperCase()
  const rule = String(row.dueRule || row.due_rule || '').toUpperCase()
  form.value = {
    id: row.id,
    orgId: row.orgId || auth.orgId || (orgs.value[0] ? orgs.value[0].id : null),
    title: row.title || '',
    cycle,
    period: row.period || 'AM',
    // 编辑回填：dueRule 与当前周期的选项对不上（后台规则改动/脏数据）就留空，逼用户重选
    dueRule: ruleIsValid(cycle, rule) ? rule : '',
    dueDate: dueDateOf(row),
    dueTime: dueTimeOf(row),
    content: row.content || ''
  }
  dialogVisible.value = true
}

async function submit() {
  const f = form.value
  if (!String(f.title || '').trim()) {
    ElMessage.warning('请填写标题')
    return
  }
  if (isDaily.value) {
    if (!f.period) {
      ElMessage.warning('请选择每日时段')
      return
    }
    if (!f.dueDate) {
      ElMessage.warning('请选择约定日期')
      return
    }
  } else {
    if (!f.dueRule) {
      ElMessage.warning(`请选择${ruleFieldLabel(f.cycle)}`)
      return
    }
    if (!f.dueTime) {
      ElMessage.warning('请选择约定时间')
      return
    }
  }
  if (canManage.value && !f.orgId) {
    ElMessage.warning('请选择接收单位')
    return
  }
  const payload = buildRoutinePayload(f)
  submitting.value = true
  try {
    if (f.id) await routineTaskApi.update(f.id, payload)
    else await routineTaskApi.create(payload)
    ElMessage.success(f.id ? '已保存' : '已新增')
    dialogVisible.value = false
    await load()
  } catch (e) {
    ElMessage.error((e && e.message) || '保存失败')
  } finally {
    submitting.value = false
  }
}

/**
 * 契约 §49.2 的前端兜底：后端没回 dueDateResolved 时按「下一周期」本地算一个日期。
 * 只用于显示，不写回后端；算不出来返回空串（那就只提示「已记入完成记录」）。
 */
function fallbackNextDate(row) {
  const fromApi = normalizeDate(pick(row, 'dueDateResolved', 'due_date_resolved'))
  if (fromApi) return fromApi
  const tomorrow = new Date()
  tomorrow.setDate(tomorrow.getDate() + 1)
  const rule = String(row.dueRule || row.due_rule || '').toUpperCase()
  const byRule = rule ? resolveNextDate(rule, tomorrow) : null
  if (byRule) return formatDate(byRule)
  // 存量数据（无规则）：DAILY 按天滚动；其它周期不猜，交给后端
  if (String(row.cycle || '').toUpperCase() === 'DAILY') return formatDate(tomorrow)
  return ''
}

/**
 * 「完成本期」= 完成本周期后自动进入下一周期（契约 §49.1/49.2）：
 * 该行保留、黄底去掉、不标「已完成」，状态列改「本周期已完成（MM-DD）」，
 * 约定时间列换成下一周期，并提示「已记入完成记录，下次：…」。
 */
async function markDone(row) {
  doneBusy.value = row.id
  try {
    const res = await routineTaskApi.done(row.id)
    const updated = res && typeof res === 'object' ? res : null
    const next = fallbackNextDate(updated || row)
    // 后端已返回新视图时以它为准；未就绪/字段缺失时本地先落状态，避免「点了没反应」
    if (updated) Object.assign(row, updated)
    if (!updated || updated.lastDoneAt === undefined) row.lastDoneAt = formatDate(new Date())
    // done 不再置 1（§49.2）；显式压掉提示标记，黄底立即消失
    row.done = false
    NOTIFY_FLAGS.forEach((k) => {
      if (typeof row[k] === 'boolean') row[k] = false
    })
    if (next) row.dueDateResolved = next
    ElMessage.success(next ? `已记入完成记录，下次：${next}` : '已记入完成记录')
    await load()
  } catch (e) {
    ElMessage.error((e && e.message) || '操作失败')
  } finally {
    doneBusy.value = null
  }
}

/** 契约 §49.4：停用 / 启用（中心、管理员） */
async function toggleEnabled(row) {
  const off = isDisabled(row)
  enabledBusy.value = row.id
  try {
    const res = off ? await routineTaskApi.enable(row.id) : await routineTaskApi.disable(row.id)
    if (res && typeof res === 'object') Object.assign(row, res)
    else row.enabled = off
    ElMessage.success(off ? '已启用' : '已停用')
    await load()
  } catch (e) {
    ElMessage.error((e && e.message) || '操作失败')
  } finally {
    enabledBusy.value = null
  }
}

/** 契约 §49.3：完成历史弹层（最近 5 条） */
function openLogs(row) {
  logsTask.value = row
  logsVisible.value = true
}


async function removeRow(row) {
  try {
    await ElMessageBox.confirm(`确认删除「${row.title || '（无标题）'}」？删除后不可恢复。`, '删除经常性工作', {
      confirmButtonText: '删除',
      cancelButtonText: '取消',
      type: 'warning'
    })
  } catch (e) {
    return
  }
  try {
    await routineTaskApi.remove(row.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    ElMessage.error((e && e.message) || '删除失败')
  }
}

/** 组织列表：录入时选「接收单位」用（后端 orgId 必填，管理员没有默认值） */
async function loadOrgs() {
  if (!canManage.value) return
  try {
    const list = await orgApi.list()
    orgs.value = Array.isArray(list) ? list : []
  } catch (e) {
    orgs.value = []
  }
}

onMounted(() => {
  loadOrgs()
  load()
})
</script>

<style scoped>
.routine {
  padding-top: 12px;
}

.rt-bar {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
  padding-bottom: 12px;
}

.rt-count {
  font-size: 18px;
  font-weight: 600;
  color: #1f2329;
}

.rt-tip {
  font-size: 16px;
  color: #5b6472;
}

.rt-actions {
  margin-left: auto;
  display: flex;
  gap: 10px;
}

.rt-error {
  margin: 0 0 12px;
  padding: 10px 14px;
  font-size: 17px;
  line-height: 1.6;
  color: #a35300;
  background: #fff7e6;
  border: 1px solid #ffd8a8;
  border-radius: 8px;
}

.rt-list {
  border: 1px solid #e8ecf1;
  border-radius: 10px;
  overflow: hidden;
}

.rt-head,
.rt-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 140px 190px 196px;
  gap: 12px;
  align-items: center;
  padding: 12px 14px;
}

/* 契约 §49：状态列要放下「本周期已完成（11-11）」，操作列要放下 完成本期/停用/历史/编辑/删除 */
.rt-list.has-ops .rt-head,
.rt-list.has-ops .rt-row {
  grid-template-columns: minmax(0, 1fr) 140px 190px 196px 236px;
}

.rt-head {
  background: #f2f4f7;
  font-size: 17px;
  font-weight: 700;
  color: #1f2329;
  white-space: nowrap;
  border-bottom: 1px solid #e8ecf1;
}

.rt-row {
  font-size: 17px;
  line-height: 1.7;
  color: #1f2329;
  border-bottom: 1px solid #eef1f5;
  background: #fff;
}

.rt-row:last-child {
  border-bottom: none;
}

.rt-row:nth-child(even) {
  background: #fafbfc;
}

/* 提示中的条目：整行醒目黄底 + 左侧橙色竖条（契约 32.3「置顶 + 标黄」）。
   文字保持近黑色，黄底上对比度足够（#1f2329 on #ffe066 ≈ 12:1）。 */
.rt-row.is-notify,
.rt-row.is-notify:nth-child(even) {
  background: #ffe066;
  border-bottom-color: #f2cf4d;
  box-shadow: inset 4px 0 0 #f08c00;
}

.rt-row.is-notify .rt-title-text {
  font-weight: 700;
}

.rt-row.is-done {
  color: #7a8290;
}

.rt-row.is-done .rt-title-text {
  text-decoration: line-through;
  text-decoration-color: #c3c9d2;
}

/* 契约 §49.4：停用行整行置灰，不参与提示、不排最前 */
.rt-row.is-disabled {
  opacity: 0.6;
  color: #7a8290;
  background: #f7f8fa;
}

.rt-row.is-disabled:nth-child(even) {
  background: #f4f5f7;
}

.rt-title {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

/* 1366 且记事本展开时列表只有 ~950px：压缩固定列，把宽度让给标题，避免标题被挤成 4 行 */
@media (max-width: 1520px) {
  .rt-head,
  .rt-row {
    grid-template-columns: minmax(0, 1fr) 106px 168px 172px;
    gap: 10px;
    padding: 11px 12px;
  }

  .rt-list.has-ops .rt-head,
  .rt-list.has-ops .rt-row {
    grid-template-columns: minmax(0, 1fr) 100px 166px 190px 216px;
  }

  .rt-ops {
    gap: 4px;
  }

  .rt-ops :deep(.el-button) {
    padding-left: 4px;
    padding-right: 4px;
    font-size: 16px;
  }
}

.rt-title-text {
  min-width: 0;
  word-break: break-word;
}

.rt-flag {
  flex: 0 0 auto;
  font-size: 16px;
  font-weight: 700;
  line-height: 1.5;
  padding: 1px 10px;
  border-radius: 999px;
  color: #fff;
  background: #d93026;
  border: 1px solid #d93026;
}

.rt-cycle,
.rt-due {
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

/* 契约 §48.5：主文案「每周三 09:00」，下方 16px 灰字「下次：yyyy-MM-dd」 */
.rt-due-main {
  line-height: 1.5;
}

.rt-due-sub {
  margin-top: 2px;
  font-size: 16px;
  line-height: 1.4;
  color: #8d95a3;
}

/* 提示行是黄底：小字改中性深灰，保住对比度又不改「灰字」口径 */
.rt-row.is-notify .rt-due-sub {
  color: #5b6472;
}

/* 弹窗底部灰色说明（契约 §48.4） */
.rt-hint {
  margin: 2px 0 0;
  padding: 0 0 2px 104px;
  font-size: 16px;
  line-height: 1.5;
  color: #8d95a3;
}

.rt-state {
  font-weight: 600;
  white-space: nowrap;
}

.st-notify {
  color: #a35300;
}

.st-todo {
  color: #1f4e79;
}

.st-done {
  color: #1a7f45;
}

/* 契约 §49.3：本周期已完成（已记入完成记录，等下个周期） */
.st-cycle-done {
  color: #1a7f45;
}

/* 契约 §49.4：已停用 */
.st-off {
  color: #8d95a3;
}

.rt-ops {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

/* Element Plus 给相邻 el-button 默认 12px 左边距，会把操作列撑宽换行 */
.rt-ops :deep(.el-button + .el-button) {
  margin-left: 0;
}

/* 「完成本期」独占一行（其余动作排下一行），窄屏也排得下 5 个按钮 */
.rt-ops :deep(.rt-op-primary) {
  flex: 0 0 100%;
  margin: 0 0 2px;
}

.rt-empty {
  padding: 40px 0 48px;
  text-align: center;
  color: #8d95a3;
}

.rt-empty-icon {
  width: 64px;
  height: 64px;
  color: #c3ccd8;
}

.rt-empty-text {
  margin-top: 10px;
  font-size: 19px;
  font-weight: 600;
  color: #5b6472;
}

.rt-empty-hint {
  margin-top: 6px;
  font-size: 16px;
}

.w-full {
  width: 100%;
}

.rt-form :deep(.el-form-item__label),
.rt-form :deep(.el-input__inner),
.rt-form :deep(.el-textarea__inner),
.rt-form :deep(.el-radio-button__inner) {
  font-size: 17px;
}
</style>
