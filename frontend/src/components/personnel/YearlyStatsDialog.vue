<template>
  <el-dialog
    :model-value="modelValue"
    title="年度统计"
    width="1120px"
    append-to-body
    class="yearly-dialog"
    data-testid="yearly-dialog"
    @update:model-value="(v) => emit('update:modelValue', v)"
    @open="load"
  >
    <div class="yd-head">
      <span class="yd-label">年份</span>
      <el-select v-model="year" class="yd-year" data-testid="yearly-year" @change="load">
        <el-option v-for="y in yearOptions" :key="y" :label="`${y} 年`" :value="y" />
      </el-select>
      <span class="yd-org" data-testid="yearly-org">单位：{{ orgLabel }}</span>
    </div>

    <el-alert
      v-if="error"
      class="yd-alert"
      type="error"
      :closable="false"
      show-icon
      :title="`年度统计加载失败：${error}`"
    >
      <el-button link type="primary" data-testid="yearly-retry" @click="load">重试</el-button>
    </el-alert>

    <div v-else v-loading="loading" class="yd-body">
      <div class="yd-summary" data-testid="yearly-summary">
        合计 <b class="yd-num">{{ summary.persons }}</b> 人 · <b class="yd-num">{{ summary.records }}</b> 条记录 · 在外
        <b class="yd-num">{{ summary.totalDays }}</b> 天
      </div>

      <div class="yd-cols">
        <section class="yd-sec">
          <div class="yd-sec-title">按类型</div>
          <el-table :data="byType" border size="small" class="yd-table" data-testid="yearly-by-type">
            <el-table-column prop="typeText" label="类型" min-width="88" />
            <el-table-column prop="records" label="人次" width="72" align="center" />
            <el-table-column prop="days" label="天数" width="72" align="center" />
          </el-table>
        </section>

        <section class="yd-sec">
          <div class="yd-sec-title">按管理人员 / 基层员工</div>
          <el-table :data="byPersonType" border size="small" class="yd-table" data-testid="yearly-by-person-type">
            <el-table-column prop="personTypeText" label="类别" min-width="88" />
            <el-table-column prop="persons" label="人数" width="60" align="center" />
            <el-table-column prop="records" label="人次" width="60" align="center" />
            <el-table-column prop="days" label="天数" width="60" align="center" />
          </el-table>
        </section>
      </div>

      <section class="yd-sec">
        <div class="yd-sec-title">按人员</div>
        <el-table
          :data="byPerson"
          border
          size="small"
          row-key="personId"
          class="yd-table"
          data-testid="yearly-by-person"
        >
          <el-table-column type="expand">
            <template #default="{ row }">
              <div class="yd-detail">
                <div class="yd-detail-title">{{ row.personName }} 的 {{ row.records }} 条明细</div>
                <el-table :data="row.detail || []" border size="small" data-testid="yearly-person-detail">
                  <el-table-column prop="typeText" label="类型" width="96" />
                  <el-table-column prop="location" label="地点" min-width="80" />
                  <el-table-column label="离队" width="132">
                    <template #default="{ row: d }">{{ fmt(d.leaveTime) }}</template>
                  </el-table-column>
                  <el-table-column label="归队" width="132">
                    <template #default="{ row: d }">{{ fmt(d.returnTime) }}</template>
                  </el-table-column>
                  <el-table-column prop="days" label="天数" width="68" align="center" />
                </el-table>
              </div>
            </template>
          </el-table-column>
          <el-table-column prop="personName" label="姓名" min-width="120" />
          <el-table-column prop="position" label="部职别" min-width="160" />
          <el-table-column prop="personTypeText" label="类别" min-width="120" />
          <el-table-column prop="records" label="次数" width="90" align="center" />
          <el-table-column prop="days" label="天数" width="90" align="center" />
        </el-table>
      </section>
    </div>

    <template #footer>
      <div class="yd-footer">
        <el-button data-testid="yearly-close" @click="emit('update:modelValue', false)">关闭</el-button>
        <el-button
          type="primary"
          :loading="exporting"
          data-testid="yearly-export"
          @click="doExport"
        >导出统计表格</el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup>
/**
 * 年度统计（增补 v2 §45.3 / §45.4 / §45.5）。
 *
 * 汇总数字、按类型 / 管理人员基层员工 / 按人员表格全部取 `GET /api/person-status/yearly`；
 * 前端只负责画表与展开明细，不做第二套天数口径。
 */
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { personStatusApi } from '../../api/index.js'
import { envelopeFromBlob, filenameFromDisposition, saveBlob } from '../../utils/download.js'
import { todayText } from '../../utils/personnel.js'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  /** 单位跟随主界面筛选（''＝全部） */
  orgId: { type: [String, Number], default: '' },
  /** 单位显示名（主界面选中的单位，'全部单位'） */
  orgLabel: { type: String, default: '全部单位' }
})
const emit = defineEmits(['update:modelValue'])

const thisYear = Number(todayText().slice(0, 4)) || new Date().getFullYear()
const yearOptions = computed(() => Array.from({ length: 5 }, (_, i) => thisYear - i))
const year = ref(thisYear)
const loading = ref(false)
const error = ref('')
const exporting = ref(false)
const data = ref(null)

const orgLabel = computed(() => props.orgLabel || '全部单位')

const summary = computed(() => {
  const s = data.value?.summary || {}
  return {
    persons: Number(s.persons) || 0,
    records: Number(s.records) || 0,
    totalDays: Number(s.totalDays) || 0
  }
})
const byType = computed(() => (Array.isArray(data.value?.byType) ? data.value.byType : []))
const byPersonType = computed(() => (Array.isArray(data.value?.byPersonType) ? data.value.byPersonType : []))
const byPerson = computed(() => (Array.isArray(data.value?.byPerson) ? data.value.byPerson : []))

function fmt(v) {
  const s = String(v || '')
  return s ? s.replace('T', ' ').slice(0, 16) : '—'
}

function yearParams() {
  return {
    year: year.value,
    orgId: props.orgId === '' || props.orgId === null || props.orgId === undefined ? undefined : props.orgId
  }
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const res = await personStatusApi.yearly(yearParams())
    data.value = res && typeof res === 'object' ? res : null
    if (!data.value) error.value = '统计接口返回为空'
  } catch (e) {
    error.value = e?.message || '接口不可用'
    data.value = null
  } finally {
    loading.value = false
  }
}

function fallbackName() {
  return `人员在位年度统计-${year.value}-${orgLabel.value}.xlsx`
}

async function doExport() {
  exporting.value = true
  try {
    const res = await personStatusApi.yearlyExport(yearParams())
    const blob = res.data
    const env = await envelopeFromBlob(blob)
    if (env && env.code !== 0) throw new Error(env.message || '导出被拒绝')
    const name = filenameFromDisposition(res.headers?.['content-disposition'], fallbackName())
    saveBlob(blob, name)
    // 验收留痕：文件名 / 字节数 / 前 2 字节（xlsx 应是 PK）
    if (typeof window !== 'undefined') {
      window.__yearlyExportLast = { bytes: blob.size, filename: name }
    }
    ElMessage.success(`已导出 ${name}`)
  } catch (e) {
    ElMessage.error(`导出失败：${e?.message || '未知错误'}`)
  } finally {
    exporting.value = false
  }
}

defineExpose({ load, data, summary, year })
</script>

<style scoped>
.yd-head {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}

.yd-label {
  font-size: 17px;
  color: #32465c;
}

.yd-year {
  width: 132px;
}

.yd-org {
  font-size: 16px;
  color: #5b6472;
}

.yd-alert {
  margin-bottom: 10px;
}

.yd-body {
  min-height: 120px;
}

.yd-summary {
  font-size: 19px;
  font-weight: 600;
  color: #1f4e79;
  background: #f2f7fc;
  border: 1px solid #dbe6f0;
  border-radius: 8px;
  padding: 8px 14px;
  margin-bottom: 12px;
  font-variant-numeric: tabular-nums;
}

.yd-num {
  font-size: 21px;
  color: #b3261e;
}

.yd-cols {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}

.yd-sec {
  margin-bottom: 12px;
  min-width: 0;
}

.yd-sec-title {
  font-size: 17px;
  font-weight: 700;
  color: #1f4e79;
  margin-bottom: 6px;
}

.yd-table {
  width: 100%;
}

.yd-detail {
  padding: 6px 10px 10px 34px;
}

.yd-detail-title {
  font-size: 16px;
  color: #5b6472;
  margin-bottom: 6px;
}

.yd-footer {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}
</style>

<style>
/* append-to-body 后 scoped 失效 */
.el-dialog.yearly-dialog .el-dialog__body {
  max-height: 64vh;
  overflow-y: auto;
  padding: 12px 20px;
}
</style>
