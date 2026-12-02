<template>
  <div class="rate-bar" data-testid="inplace-rate-bar">
    <div v-if="loading" class="rate-line rate-muted" data-testid="rate-loading">统计中…</div>

    <!-- 接口未就绪 / 失败：只影响这一条，不挡表格（§43.2 兜底要求） -->
    <div v-else-if="error" class="rate-line rate-error" data-testid="rate-error">
      <span class="rate-error-text">统计数据暂不可用</span>
      <el-button link type="primary" class="rate-retry" data-testid="rate-retry" @click="load">重试</el-button>
    </div>

    <div v-else-if="empty" class="rate-line rate-muted" data-testid="rate-empty">暂无人员数据</div>

    <div v-else class="rate-cards" data-testid="rate-text">
      <div v-for="g in groups" :key="g.key" class="rate-card" :class="toneOf(g)">
        <div class="rc-top">
          <span class="rc-label">{{ g.label }}</span>
          <span class="rc-paren" data-testid="rate-paren">{{ g.inPlace }}/{{ g.total }}</span>
        </div>
        <div class="rc-num"><span data-testid="rate-num">{{ g.rateText }}</span><span class="rc-pct">%</span></div>
        <div class="rc-track"><i :style="{ width: Math.max(0, Math.min(100, Number(g.rate) || 0)) + '%' }"></i></div>
      </div>
    </div>
  </div>
</template>

<script setup>
/**
 * 在位率统计条（增补 v2 §43.2/§43.3）。
 *
 * 两个 Tab（人员信息 / 人员在位状态）共用同一条：数据全部来自后端
 * `GET /api/person-status/rate?orgId=&date=`，前端不做第二套口径推算。
 * 接口未就绪或失败时只把这一条降级为「统计数据暂不可用 + 重试」，绝不影响表格本身。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { personStatusApi } from '../../api/index.js'
import { todayText } from '../../utils/personnel.js'

const props = defineProps({
  /** 当前组织筛选值（''/null＝全部），切换后统计同步刷新 */
  orgId: { type: [String, Number], default: '' },
  /** 查询日期 yyyy-MM-dd，缺省＝今天（后端按当天实时计算） */
  date: { type: String, default: '' }
})

/** 数值分档着色：≥90 绿、80-90 橙、<80 红 */
function toneOf(g) {
  // groups 里可能只有 rateText（如 '85.7'），两种都兼容
  const r = Number(g.rate ?? String(g.rateText ?? '').replace('%', '')) || 0
  if (r >= 90) return 'is-good'
  if (r >= 80) return 'is-warn'
  return 'is-bad'
}

const loading = ref(false)
const error = ref('')
const data = ref(null)

/** 百分比固定一位小数：与后端 rate 精度一致（§43.2 HALF_UP 一位） */
function rateText(v) {
  const n = Number(v)
  if (!Number.isFinite(n)) return '0.0'
  return n.toFixed(1)
}

function groupOf(raw) {
  const g = raw && typeof raw === 'object' ? raw : {}
  const total = Number(g.total) || 0
  const inPlace = Number(g.inPlace) || 0
  return { total, inPlace, rateText: rateText(g.rate) }
}

const groups = computed(() => {
  const d = data.value || {}
  const total = groupOf(d.total)
  const officer = groupOf(d.officer)
  const soldier = groupOf(d.soldier)
  return [
    { key: 'total', label: '在位率', ...total },
    { key: 'officer', label: '管理人员', ...officer },
    { key: 'soldier', label: '基层员工', ...soldier }
  ]
})

/** total=0 时显示「暂无人员数据」（§43.3） */
const empty = computed(() => {
  if (!data.value) return true
  return groupOf(data.value.total).total === 0
})

async function load() {
  loading.value = true
  error.value = ''
  try {
    const res = await personStatusApi.rate({
      orgId: props.orgId === '' || props.orgId === null || props.orgId === undefined ? undefined : props.orgId,
      date: props.date || todayText()
    })
    data.value = res && typeof res === 'object' && 'total' in res ? res : null
    if (!data.value) error.value = '统计接口返回为空'
  } catch (e) {
    error.value = e?.message || '统计接口不可用'
    data.value = null
  } finally {
    loading.value = false
  }
}

watch(
  () => [props.orgId, props.date],
  () => load()
)

onMounted(load)

defineExpose({ load, text: () => (error.value ? '统计数据暂不可用' : empty.value ? '暂无人员数据' : groups.value) })
</script>

<style scoped>
.rate-bar {
  margin-bottom: 12px;
  padding: 10px 16px;
  background: #f7fafd;
  border: 1px solid #dbe6f0;
  border-left: 4px solid var(--brand, #1f4e79);
  border-radius: 10px;
  /* 统计条自成一行：不参与表格横向滚动，也不参与列设置 */
  overflow-x: auto;
  white-space: nowrap;
}

.rate-line {
  display: block;
  font-size: 18px;
  line-height: 1.7;
  color: #32465c;
  white-space: nowrap;
}

.rate-group {
  display: inline;
  white-space: nowrap;
}

.rate-label {
  font-size: 18px;
  color: #445a72;
}

.rate-num {
  font-size: 22px;
  font-weight: 700;
  color: #1f4e79;
  font-variant-numeric: tabular-nums;
  letter-spacing: 0.5px;
}

.rate-paren {
  font-size: 18px;
  color: #5b6b7c;
  font-variant-numeric: tabular-nums;
}

.rate-sep {
  font-size: 18px;
  color: #a9b8c8;
}

.rate-muted {
  color: #7a8290;
  font-size: 18px;
}

.rate-error {
  color: #a3140a;
  gap: 10px;
}

.rate-error-text {
  font-size: 18px;
  font-weight: 600;
}

.rate-retry {
  font-size: 17px;
}

/* ——— §美化：在位率卡片 ——— */
.rate-bar {
  margin: 4px 0 14px;
}

.rate-cards {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
}

.rate-card {
  border-radius: 12px;
  padding: 12px 16px 14px;
  border: 1px solid #dbe4ee;
  background: linear-gradient(180deg, #ffffff 0%, #f4f8fc 100%);
  box-shadow: 0 1px 3px rgba(16, 57, 92, 0.06);
}

.rate-card.is-good {
  border-color: #b7e2c9;
  background: linear-gradient(180deg, #f3fbf6 0%, #e6f6ec 100%);
}

.rate-card.is-warn {
  border-color: #f3dcaa;
  background: linear-gradient(180deg, #fffbf2 0%, #fdf2da 100%);
}

.rate-card.is-bad {
  border-color: #f2c2bd;
  background: linear-gradient(180deg, #fff7f6 0%, #fde9e6 100%);
}

.rc-top {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
}

.rc-label {
  font-size: 18px;
  font-weight: 600;
  color: #26425e;
}

.rc-paren {
  font-size: 16px;
  color: #6b7c8f;
  font-variant-numeric: tabular-nums;
}

.rc-num {
  margin-top: 2px;
  font-size: 30px;
  font-weight: 700;
  line-height: 1.15;
  color: #10395c;
  font-variant-numeric: tabular-nums;
}

.rate-card.is-good .rc-num { color: #1a7f45; }
.rate-card.is-warn .rc-num { color: #b26a00; }
.rate-card.is-bad  .rc-num { color: #c62d20; }

.rc-pct {
  font-size: 18px;
  font-weight: 600;
  margin-left: 2px;
}

.rc-track {
  margin-top: 8px;
  height: 6px;
  border-radius: 999px;
  background: rgba(16, 57, 92, 0.10);
  overflow: hidden;
}

.rc-track i {
  display: block;
  height: 100%;
  border-radius: 999px;
  background: #1f4e79;
  transition: width 0.4s ease;
}

.rate-card.is-good .rc-track i { background: #26a35c; }
.rate-card.is-warn .rc-track i { background: #e09a1b; }
.rate-card.is-bad  .rc-track i { background: #d93026; }

.rate-line { font-size: 18px; }
</style>
