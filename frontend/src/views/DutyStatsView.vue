<template>
  <AppLayout>
    <div class="page-wrap">
      <el-card shadow="never" class="card" body-style="padding: 16px 18px 18px">
        <div class="bar">
          <div class="bar-left">
            <span class="page-title">公共勤务</span>
            <span class="muted">共享表 · 所有账号都能看，只能改/删自己录的行</span>
          </div>
          <div class="bar-right">
            <el-button :loading="loading" @click="reload">刷新</el-button>
            <!-- 增补 v2 第 33.2 节：访客只读，写按钮全部隐藏 -->
            <el-button v-if="!readOnly" type="primary" @click="openCreate">+ 新增一行</el-button>
          </div>
        </div>

        <!-- 顶部：查找 / 单位筛选 / 类型筛选 / 排序 / 统计 -->
        <div class="filters">
          <el-input
            v-model="keyword"
            class="f-keyword"
            placeholder="查找：人员 / 时间 / 备注 / 单位 / 类型"
            clearable
            @keyup.enter="reload"
            @clear="reload"
          />
          <el-select v-model="unitFilter" class="f-select" placeholder="单位" @change="reload">
            <el-option label="全部单位" value="" />
            <el-option v-for="u in UNITS" :key="u" :label="u" :value="u" />
          </el-select>
          <el-select v-model="typeFilter" class="f-select" placeholder="类型" @change="reload">
            <el-option label="全部类型" value="" />
            <el-option v-for="t in DUTY_TYPES" :key="t" :label="t" :value="t" />
          </el-select>
          <el-select v-model="sortKey" class="f-select" placeholder="排序" data-testid="duty-sort" @change="reload">
            <el-option label="录入时间（新→旧）" value="createdDesc" />
            <el-option label="录入时间（旧→新）" value="createdAsc" />
            <el-option label="业务时间（新→旧）" value="timeDesc" />
            <el-option label="业务时间（旧→新）" value="timeAsc" />
            <el-option label="按单位（一部→二部→技术组）" value="unit" />
          </el-select>
          <el-button @click="reload">查找</el-button>
          <el-button :type="showStats ? 'primary' : 'default'" @click="toggleStats">统计</el-button>
        </div>

        <!-- 统计面板：按单位计数 + 按类型计数（对当前筛选结果计数，与表格完全一致） -->
        <div v-if="showStats" class="stats" data-testid="duty-stats-panel">
          <div class="stats-block">
            <div class="stats-title">按单位统计</div>
            <div class="stats-rows">
              <span v-for="s in unitCounts" :key="s.name" class="stats-item" data-testid="stat-unit">
                {{ s.name }}：<b>{{ s.count }}</b> 条
              </span>
            </div>
          </div>
          <div class="stats-block">
            <div class="stats-title">按类型统计</div>
            <div class="stats-rows">
              <span v-for="s in typeCounts" :key="s.name" class="stats-item" data-testid="stat-type">
                {{ s.name }}：<b>{{ s.count }}</b> 条
              </span>
            </div>
          </div>
          <div class="stats-total">合计 <b>{{ rows.length }}</b> 条</div>
        </div>

        <el-alert
          v-if="loadError"
          class="notice"
          type="error"
          :closable="false"
          show-icon
          :title="`公共勤务加载失败：${loadError}`"
        >
          <div class="err-row">
            <span>接口暂不可用时可稍后重试；若刚部署新版本，请确认后端已启动。</span>
            <el-button link type="primary" @click="reload">点击重试</el-button>
          </div>
        </el-alert>

        <el-table
          v-else
          class="duty-table"
          v-loading="loading"
          :data="rows"
          border
          row-key="id"
          empty-text="还没有记录，点右上角「+ 新增一行」"
        >
          <el-table-column label="单位" width="96">
            <template #default="{ row }">
              <el-select v-if="isEditing(row)" v-model="editDraft.unit" size="default" class="cell-select">
                <el-option v-for="u in UNITS" :key="u" :label="u" :value="u" />
              </el-select>
              <span v-else>{{ row.unit || '—' }}</span>
            </template>
          </el-table-column>

          <el-table-column label="公共勤务类型" width="152">
            <template #default="{ row }">
              <el-select v-if="isEditing(row)" v-model="editDraft.dutyType" size="default" class="cell-select">
                <el-option v-for="t in DUTY_TYPES" :key="t" :label="t" :value="t" />
              </el-select>
              <span v-else>{{ row.dutyType || '—' }}</span>
            </template>
          </el-table-column>

          <el-table-column label="人员" min-width="120">
            <template #default="{ row }">
              <el-input v-if="isEditing(row)" v-model="editDraft.person" size="default" />
              <span v-else class="wrap-text">{{ row.person || '—' }}</span>
            </template>
          </el-table-column>

          <el-table-column label="时间" width="140">
            <template #default="{ row }">
              <el-input v-if="isEditing(row)" v-model="editDraft.timeText" size="default" />
              <span v-else class="wrap-text num">{{ row.timeText || '—' }}</span>
            </template>
          </el-table-column>

          <el-table-column label="备注" min-width="130">
            <template #default="{ row }">
              <el-input v-if="isEditing(row)" v-model="editDraft.note" size="default" />
              <span v-else class="wrap-text">{{ row.note || '—' }}</span>
            </template>
          </el-table-column>

          <!-- 增补 v2 第 27.3 节：录入单位/录入时间由后端自动填充，前端只读、不可编辑 -->
          <el-table-column label="录入单位" width="110" class-name="cell-entry-unit">
            <template #default="{ row }">
              <span class="wrap-text" data-testid="cell-entry-unit">{{ row.entryUnit || '—' }}</span>
            </template>
          </el-table-column>

          <el-table-column label="录入时间" width="185" class-name="cell-entry-time">
            <template #default="{ row }">
              <span class="wrap-text num" data-testid="cell-entry-time">{{ row.entryTime || '—' }}</span>
            </template>
          </el-table-column>

          <el-table-column label="操作" width="140" fixed="right">
            <template #default="{ row }">
              <!-- 别人的行只读：操作列显示「—」（增补 v2 第 25.3 节） -->
              <template v-if="isMine(row) && !readOnly">
                <template v-if="isEditing(row)">
                  <el-button type="primary" link :loading="saving" @click="saveEdit(row)">保存</el-button>
                  <el-button link @click="cancelEdit">取消</el-button>
                </template>
                <template v-else>
                  <el-button type="primary" link @click="startEdit(row)">编辑</el-button>
                  <el-button type="danger" link @click="removeRow(row)">删除</el-button>
                </template>
              </template>
              <span v-else class="muted" data-testid="op-none">—</span>
            </template>
          </el-table-column>
        </el-table>
      </el-card>

      <!-- 新增一行：单位默认＝自己单位 -->
      <el-dialog v-model="createVisible" title="新增公共勤务" width="520px">
        <el-form :model="createDraft" label-width="120px">
          <el-form-item label="单位">
            <el-select v-model="createDraft.unit" placeholder="选择单位" style="width: 100%">
              <el-option v-for="u in UNITS" :key="u" :label="u" :value="u" />
            </el-select>
          </el-form-item>
          <el-form-item label="公共勤务类型">
            <el-select v-model="createDraft.dutyType" placeholder="选择类型" style="width: 100%">
              <el-option v-for="t in DUTY_TYPES" :key="t" :label="t" :value="t" />
            </el-select>
          </el-form-item>
          <el-form-item label="人员">
            <el-input v-model="createDraft.person" placeholder="如 张三、李四" />
          </el-form-item>
          <el-form-item label="时间">
            <el-input v-model="createDraft.timeText" placeholder="如 11月9日 上午 / 11.9-11.11" />
          </el-form-item>
          <el-form-item label="备注">
            <el-input v-model="createDraft.note" placeholder="可空" />
          </el-form-item>
        </el-form>
        <template #footer>
          <el-button @click="createVisible = false">取消</el-button>
          <el-button type="primary" :loading="creating" @click="doCreate">保存</el-button>
        </template>
      </el-dialog>
    </div>
  </AppLayout>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import AppLayout from '../components/AppLayout.vue'
import { dutyStatApi } from '../api/index.js'
import { useAuthStore } from '../stores/auth.js'

// 契约 25.3：单位与类型都是固定选项，不走后端字典
const UNITS = ['一部', '二部', '技术组']
const DUTY_TYPES = ['纪律监督员', '文体教员', '大型勤务', '小型勤务']

const auth = useAuthStore()
/** 增补 v2 第 33.2 节：访客只读 —— 新增/编辑/删除全部隐藏（查找、统计、刷新是读操作，保留） */
const readOnly = computed(() => auth.isVisitor)

const rows = ref([])
const loading = ref(false)
const loadError = ref('')
const keyword = ref('')
const unitFilter = ref('')
const typeFilter = ref('')
const sortKey = ref('createdDesc')
const showStats = ref(false)

const creating = ref(false)
const createVisible = ref(false)
const createDraft = reactive({ unit: '', dutyType: '', person: '', timeText: '', note: '' })

/** 正在内联编辑的行 id + 该行的草稿 */
const editingId = ref(null)
const editDraft = reactive({ unit: '', dutyType: '', person: '', timeText: '', note: '' })
const saving = ref(false)

const myUserId = computed(() => auth.user?.id ?? null)

/** 后端用 ownerUserId 判定归属；没有该字段时退回 ownerName 与本账号姓名比对 */
function isMine(row) {
  if (row.mine === true) return true
  if (row.ownerUserId !== undefined && row.ownerUserId !== null && myUserId.value !== null) {
    return Number(row.ownerUserId) === Number(myUserId.value)
  }
  const owner = row.ownerName || row.owner || ''
  return !!owner && owner === auth.displayName
}

function isEditing(row) {
  return editingId.value !== null && Number(editingId.value) === Number(row.id)
}

/**
 * 后端 sort 白名单：id/unit/dutyType/person/timeText/note/ownerName/createdAt/updatedAt。
 * 「录入时间」→ createdAt（真实录入时刻，与通知列表口径一致）；
 * 「业务时间」→ timeText（表里「时间」列是自由文本）。
 */
function sortParams() {
  if (sortKey.value === 'createdAsc') return { sort: 'createdAt', order: 'asc' }
  if (sortKey.value === 'timeAsc') return { sort: 'timeText', order: 'asc' }
  if (sortKey.value === 'timeDesc') return { sort: 'timeText', order: 'desc' }
  if (sortKey.value === 'unit') return { sort: 'unit', order: 'asc' }
  return { sort: 'createdAt', order: 'desc' }
}

function friendly(e, fallback) {
  if (e?.status === 404 || e?.code === 404) return `${fallback}：接口暂不可用（后端可能尚未部署）`
  if (e?.code === 403 || e?.status === 403) return '只能修改或删除自己录入的行'
  return `${fallback}：${e?.message || '未知错误'}`
}

async function reload() {
  loading.value = true
  loadError.value = ''
  editingId.value = null
  try {
    const res = await dutyStatApi.list({
      keyword: keyword.value.trim(),
      unit: unitFilter.value,
      dutyType: typeFilter.value,
      ...sortParams()
    })
    const arr = Array.isArray(res) ? res : res?.items || []
    rows.value = arr.slice()
  } catch (e) {
    loadError.value = friendly(e, '加载失败')
    rows.value = []
  } finally {
    loading.value = false
  }
}

function toggleStats() {
  showStats.value = !showStats.value
}

/** 计数按固定顺序输出（缺失项补 0），避免统计面板跳来跳去 */
function countsOf(field, keys) {
  const map = new Map()
  rows.value.forEach((r) => {
    const k = r[field] || '未填'
    map.set(k, (map.get(k) || 0) + 1)
  })
  const ordered = keys.map((k) => ({ name: k, count: map.get(k) || 0 }))
  const extra = [...map.keys()].filter((k) => !keys.includes(k)).map((k) => ({ name: k, count: map.get(k) }))
  return [...ordered, ...extra]
}

const unitCounts = computed(() => countsOf('unit', UNITS))
const typeCounts = computed(() => countsOf('dutyType', DUTY_TYPES))

function openCreate() {
  createDraft.unit = UNITS.includes(auth.orgName) ? auth.orgName : UNITS[0]
  createDraft.dutyType = DUTY_TYPES[0]
  createDraft.person = ''
  createDraft.timeText = ''
  createDraft.note = ''
  createVisible.value = true
}

async function doCreate() {
  if (creating.value) return
  if (!createDraft.unit) {
    ElMessage.warning('请选择单位')
    return
  }
  if (!createDraft.dutyType) {
    ElMessage.warning('请选择公共勤务类型')
    return
  }
  creating.value = true
  try {
    await dutyStatApi.create({
      unit: createDraft.unit,
      dutyType: createDraft.dutyType,
      person: createDraft.person,
      timeText: createDraft.timeText,
      note: createDraft.note
    })
    createVisible.value = false
    ElMessage.success('已新增一行')
    await reload()
  } catch (e) {
    ElMessage.error(friendly(e, '新增失败'))
  } finally {
    creating.value = false
  }
}

function startEdit(row) {
  if (!isMine(row)) return
  editingId.value = row.id
  editDraft.unit = row.unit || UNITS[0]
  editDraft.dutyType = row.dutyType || DUTY_TYPES[0]
  editDraft.person = row.person || ''
  editDraft.timeText = row.timeText || ''
  editDraft.note = row.note || ''
}

function cancelEdit() {
  editingId.value = null
}

async function saveEdit(row) {
  if (saving.value) return
  saving.value = true
  try {
    await dutyStatApi.update(row.id, {
      unit: editDraft.unit,
      dutyType: editDraft.dutyType,
      person: editDraft.person,
      timeText: editDraft.timeText,
      note: editDraft.note
    })
    editingId.value = null
    ElMessage.success('已保存')
    await reload()
  } catch (e) {
    ElMessage.error(friendly(e, '保存失败'))
  } finally {
    saving.value = false
  }
}

async function removeRow(row) {
  try {
    await ElMessageBox.confirm(
      `确认删除这一行？\n${row.unit || ''} / ${row.dutyType || ''} / ${row.person || ''} / ${row.timeText || ''}`,
      '删除公共勤务',
      { confirmButtonText: '确认删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch (e) {
    return
  }
  try {
    await dutyStatApi.remove(row.id)
    ElMessage.success('已删除')
    await reload()
  } catch (e) {
    ElMessage.error(friendly(e, '删除失败'))
  }
}

onMounted(reload)
</script>

<style scoped>
.bar {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}

.bar-left {
  display: flex;
  align-items: baseline;
  gap: 12px;
  flex-wrap: wrap;
}

.bar-right {
  display: flex;
  gap: 10px;
}

.filters {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}

.f-keyword {
  width: 320px;
}

.f-select {
  width: 200px;
}

.stats {
  display: flex;
  gap: 26px;
  flex-wrap: wrap;
  align-items: flex-start;
  border: 1px solid #d9e6f7;
  background: #f5f9ff;
  border-radius: 10px;
  padding: 14px 18px;
  margin-bottom: 16px;
}

.stats-block {
  min-width: 240px;
}

.stats-title {
  font-size: 19px;
  font-weight: 700;
  color: #1f4e79;
  margin-bottom: 8px;
}

.stats-rows {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.stats-item {
  font-size: 19px;
  font-variant-numeric: tabular-nums;
}

.stats-total {
  font-size: 19px;
  font-weight: 700;
  align-self: center;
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

.cell-select {
  width: 100%;
}

.wrap-text {
  white-space: pre-wrap;
  word-break: break-word;
}

/* 录入时间 `2026-11-10 20:02` 是定长短串，保持一行（列宽 185 足够） */
.cell-entry-time .wrap-text,
.el-table .cell-entry-time .cell {
  white-space: nowrap;
}
</style>
