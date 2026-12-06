<template>
  <AppLayout>
    <div class="page-wrap">
      <el-card shadow="never" class="card" body-style="padding: 16px 18px 20px">
        <div class="bar">
          <div class="bar-left">
            <span class="page-title">通知态势</span>
            <span class="muted">{{ scopeText }}</span>
          </div>
          <div class="bar-right">
            <el-button :loading="loading" @click="load">刷新</el-button>
          </div>
        </div>

        <el-alert
          v-if="errMsg"
          class="alert"
          type="error"
          :title="errMsg"
          show-icon
          :closable="false"
        />

        <div v-loading="loading" class="body">
          <!-- 空态：范围内一条通知都没有时整页文案，不报警、不除零 -->
          <div v-if="isEmpty" class="empty" data-testid="dash-empty">
            <svg class="empty-icon" viewBox="0 0 64 64" aria-hidden="true">
              <circle cx="32" cy="32" r="23" fill="none" stroke="#c8d8e6" stroke-width="3" />
              <path d="M20 33h24" stroke="#c8d8e6" stroke-width="3" stroke-linecap="round" />
            </svg>
            <div class="empty-text">当前范围内还没有通知</div>
          </div>

          <template v-else-if="data">
            <!-- ① 四张数字卡 -->
            <section class="stats">
              <div class="stat">
                <div class="stat-label">通知总数</div>
                <div class="stat-value">{{ totals.notices }}</div>
                <div class="stat-sub">{{ scopeSubText }}</div>
              </div>
              <div class="stat stat-rate">
                <div class="stat-label">整条完成率</div>
                <div class="stat-value big">{{ pct(totals.completeRate) }}</div>
                <div class="stat-sub">已完成 {{ totals.complete }} / {{ totals.notices }}</div>
              </div>
              <div class="stat">
                <div class="stat-label">在办</div>
                <div class="stat-value">{{ totals.open }}</div>
                <div class="stat-sub">未整条完成</div>
              </div>
              <div class="stat">
                <div class="stat-label">逾期</div>
                <div class="stat-value" :class="{ danger: totals.overdue > 0 }">{{ totals.overdue }}</div>
                <div class="stat-sub">当前有效节点已过期</div>
              </div>
            </section>

            <!-- ② 完成度环形图（纯 SVG：circle + stroke-dasharray，两段＝完成 / 在办） -->
            <section class="block">
              <div class="section-title">整条完成度</div>
              <div class="ring-wrap">
                <svg class="ring" viewBox="0 0 200 200" role="img" :aria-label="`整条完成率 ${pct(totals.completeRate)}`">
                  <g transform="rotate(-90 100 100)">
                    <circle cx="100" cy="100" :r="RING_R" fill="none" stroke="#e3eaf2" :stroke-width="RING_W" />
                    <circle
                      cx="100"
                      cy="100"
                      :r="RING_R"
                      fill="none"
                      stroke="#1a7f45"
                      :stroke-width="RING_W"
                      :stroke-dasharray="ringDash"
                      stroke-linecap="butt"
                    />
                  </g>
                  <text x="100" y="98" text-anchor="middle" class="ring-pct">{{ pct(totals.completeRate) }}</text>
                  <text x="100" y="126" text-anchor="middle" class="ring-sub">
                    {{ totals.complete }} / {{ totals.notices }}
                  </text>
                </svg>
                <div class="ring-legend">
                  <div class="lg"><i class="dot dot-done"></i>已完成 <b>{{ totals.complete }}</b> 条</div>
                  <div class="lg"><i class="dot dot-open"></i>在办 <b>{{ totals.open }}</b> 条</div>
                  <div class="lg"><i class="dot dot-over"></i>其中逾期 <b>{{ totals.overdue }}</b> 条</div>
                </div>
              </div>
            </section>

            <!-- ③ 接收单位状态堆叠横条（四段色，段太窄只留 title 悬浮） -->
            <section class="block">
              <div class="section-title">接收单位状态</div>
              <div class="legend">
                <span v-for="s in statusMeta" :key="s.status" class="lg">
                  <i class="dot" :style="{ background: s.color }"></i>{{ s.text }}
                </span>
              </div>
              <div v-if="!unitsWithStatus" class="hint" data-testid="dash-unit-note">
                当前接口未提供每单位状态拆分，堆叠条按「已完成 / 在办」两段显示
              </div>
              <div class="unit-rows">
                <div v-for="u in byUnit" :key="u.orgId" class="row-group">
                  <button type="button" class="row-head" :data-testid="`unit-row-${u.orgId}`" @click="toggleUnit(u)">
                    <span class="row-name">{{ u.orgName }}</span>
                    <span class="row-count">{{ u.notices }} 条</span>
                    <span class="stack">
                      <span
                        v-for="seg in unitSegments(u)"
                        :key="seg.status"
                        class="seg"
                        :style="{ width: segWidth(seg.count, u.notices), background: seg.color }"
                        :title="`${seg.text}：${seg.count} 条`"
                      >
                        <span v-if="segWide(seg.count, u.notices)" class="seg-num">{{ seg.count }}</span>
                      </span>
                    </span>
                    <span class="row-rate">{{ pct(u.rate) }}</span>
                    <span class="row-count2">{{ u.done }}/{{ u.notices }}</span>
                    <span class="caret">{{ expandedUnit === u.orgId ? '收起' : '明细' }}</span>
                  </button>
                  <div v-if="expandedUnit === u.orgId" class="drill" :data-testid="`unit-drill-${u.orgId}`">
                    <ul v-if="u.items && u.items.length" class="drill-list">
                      <li v-for="it in u.items" :key="it.noticeId" class="drill-item" @click="openNotice(it.noticeId)">
                        <span class="di-title">{{ it.title }}</span>
                        <span class="di-tags">
                          <span class="tag" :class="it.complete ? 'tag-done' : 'tag-run'">
                            {{ it.complete ? '已完成' : '在办' }}
                          </span>
                          <span v-if="it.overdue" class="tag tag-over">逾期</span>
                          <span class="di-units">{{ num(it.doneUnits) }}/{{ num(it.totalUnits) }} 单位完成</span>
                        </span>
                      </li>
                    </ul>
                    <div v-else class="drill-empty">该单位当前没有可展开的通知</div>
                    <div v-if="num(u.more) > 0" class="drill-more">另有 {{ num(u.more) }} 条</div>
                  </div>
                </div>
                <div v-if="!byUnit.length" class="drill-empty">范围内没有接收单位记录</div>
              </div>
            </section>

            <!-- ④ 分类完成率横条（点行展开明细，与③同款下钻） -->
            <section class="block">
              <div class="section-title">分类完成率</div>
              <div class="unit-rows">
                <div v-for="c in byCategory" :key="c.category" class="row-group">
                  <button type="button" class="row-head" :data-testid="`cat-row-${c.category}`" @click="toggleCat(c)">
                    <span class="row-name">{{ c.category || '未分类' }}</span>
                    <span class="row-count">{{ c.notices }} 条</span>
                    <span class="stack single">
                      <span class="seg" :style="{ width: segWidth(c.complete, c.notices), background: COLORS.done }"></span>
                    </span>
                    <span class="row-rate">{{ pct(c.rate) }}</span>
                    <span class="row-count2">{{ c.complete }}/{{ c.notices }}</span>
                    <span class="caret">{{ expandedCat === c.category ? '收起' : '明细' }}</span>
                  </button>
                  <div v-if="expandedCat === c.category" class="drill" :data-testid="`cat-drill-${c.category}`">
                    <ul v-if="c.items && c.items.length" class="drill-list">
                      <li v-for="it in c.items" :key="it.noticeId" class="drill-item" @click="openNotice(it.noticeId)">
                        <span class="di-title">{{ it.title }}</span>
                        <span class="di-tags">
                          <span class="tag" :class="it.complete ? 'tag-done' : 'tag-run'">
                            {{ it.complete ? '已完成' : '在办' }}
                          </span>
                          <span v-if="it.overdue" class="tag tag-over">逾期</span>
                          <span class="di-units">{{ num(it.doneUnits) }}/{{ num(it.totalUnits) }} 单位完成</span>
                        </span>
                      </li>
                    </ul>
                    <div v-else class="drill-empty">该分类当前没有可展开的通知</div>
                    <div v-if="num(c.more) > 0" class="drill-more">另有 {{ num(c.more) }} 条</div>
                  </div>
                </div>
                <div v-if="!byCategory.length" class="drill-empty">范围内没有分类数据</div>
              </div>
            </section>

            <!-- ⑤ 长期 / 短期对比（双小环） -->
            <section class="block">
              <div class="section-title">长期 / 短期对比</div>
              <div class="wt">
                <div v-for="w in workTypeRows" :key="w.workType" class="wt-item">
                  <svg class="ring mini" viewBox="0 0 120 120" role="img" :aria-label="`${w.label}完成率 ${pct(w.rate)}`">
                    <g transform="rotate(-90 60 60)">
                      <circle cx="60" cy="60" :r="MINI_R" fill="none" stroke="#e3eaf2" :stroke-width="MINI_W" />
                      <circle
                        cx="60"
                        cy="60"
                        :r="MINI_R"
                        fill="none"
                        :stroke="w.color"
                        :stroke-width="MINI_W"
                        :stroke-dasharray="miniDash(w.rate)"
                      />
                    </g>
                    <text x="60" y="58" text-anchor="middle" class="mini-pct">{{ pct(w.rate) }}</text>
                    <text x="60" y="80" text-anchor="middle" class="mini-sub">{{ w.complete }}/{{ w.notices }}</text>
                  </svg>
                  <div class="wt-label">{{ w.label }}</div>
                  <div class="wt-sub">{{ w.notices }} 条 · 已完成 {{ w.complete }} 条</div>
                </div>
              </div>
            </section>

            <!-- ⑥ 最紧迫 TOP5（按当前有效节点时间升序：升序第一个未完成节点，全完成取最后一个） -->
            <section class="block">
              <div class="section-title">最紧迫 TOP5</div>
              <ul v-if="urgent.length" class="urgent">
                <li v-for="(u, i) in urgent" :key="u.noticeId" class="urgent-item" @click="openNotice(u.noticeId)">
                  <span class="ur-rank">{{ i + 1 }}</span>
                  <span class="ur-title">{{ u.title }}</span>
                  <span class="ur-cat">{{ u.category }}</span>
                  <span class="ur-time">{{ u.nodeTime || '—' }}</span>
                  <span class="ur-days" :class="{ danger: u.overdue }">{{ daysText(u) }}</span>
                </li>
              </ul>
              <div v-else class="drill-empty">没有在办的通知</div>
            </section>
          </template>
        </div>
      </el-card>
    </div>
  </AppLayout>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import AppLayout from '../components/AppLayout.vue'
import { noticeApi } from '../api/index.js'

const router = useRouter()

// 环半径 / 描边宽度：周长由半径算出，dasharray 全部从这里推导，改尺寸不用改公式
const RING_R = 78
const RING_W = 16
const MINI_R = 46
const MINI_W = 14
const RING_C = 2 * Math.PI * RING_R
const MINI_C = 2 * Math.PI * MINI_R

/** 四状态配色：沿用全局状态口径（灰=未查看 / 青=已查看 / 橙=已受理 / 绿=已完成） */
const COLORS = {
  unviewed: '#a9b7c6',
  viewed: '#0e7490',
  accepted: '#c25e00',
  done: '#1a7f45',
  openSeg: '#8fa6bd'
}
const STATUS_META = [
  { status: 'UNVIEWED', text: '未查看', color: COLORS.unviewed },
  { status: 'VIEWED', text: '已查看', color: COLORS.viewed },
  { status: 'ACCEPTED', text: '已受理', color: COLORS.accepted },
  { status: 'DONE', text: '已完成', color: COLORS.done }
]
const WT_META = [
  { workType: 'LONG', label: '长期', color: '#1f4e79' },
  { workType: 'SHORT', label: '短期', color: '#c25e00' }
]

const loading = ref(false)
const data = ref(null)
const errMsg = ref('')
const expandedUnit = ref(null)
const expandedCat = ref(null)

/** 数字兜底：接口给 null/undefined/字符串都不产生 NaN */
function num(v) {
  const n = Number(v)
  return Number.isFinite(n) ? n : 0
}
/** 比率：分母为 0 一律 0（除零保护，空范围 / 空分组都不出 NaN） */
function rate(n, d) {
  const dn = num(d)
  return dn > 0 ? num(n) / dn : 0
}
function clamp01(v) {
  const n = num(v)
  return n < 0 ? 0 : n > 1 ? 1 : n
}
/** 百分比：固定 1 位小数*/
function pct(v) {
  return `${(clamp01(v) * 100).toFixed(1)}%`
}
/** 条形段宽度：按分母算百分比，分母为 0 时宽度 0 */
function segWidth(n, d) {
  return `${(rate(n, d) * 100).toFixed(3)}%`
}
/** 段太窄时不显示数字，只留 title 悬浮*/
function segWide(n, d) {
  return rate(n, d) >= 0.12
}

const totals = computed(
  () => data.value?.totals || { notices: 0, complete: 0, open: 0, overdue: 0, completeRate: 0 }
)
const byStatus = computed(() => data.value?.byStatus || [])
const statusMeta = computed(() => {
  const list = byStatus.value
  if (!Array.isArray(list) || !list.length) return STATUS_META
  // 后端顺序固定（未查看→已查看→已受理→已完成），配色按 status 查表，未知状态退化灰色
  return list.map((s) => {
    const meta = STATUS_META.find((x) => x.status === s.status)
    return { status: s.status, text: s.text || meta?.text || s.status, color: meta?.color || COLORS.unviewed }
  })
})
const byUnit = computed(() => (Array.isArray(data.value?.byUnit) ? data.value.byUnit : []))
const byCategory = computed(() => (Array.isArray(data.value?.byCategory) ? data.value.byCategory : []))
const urgent = computed(() => (Array.isArray(data.value?.urgent) ? data.value.urgent : []))
/** 是否每个单位都带了四状态拆分（接口未提供时退化为两段，见 出入说明） */
const unitsWithStatus = computed(
  () => byUnit.value.length > 0 && byUnit.value.every((u) => Array.isArray(u.statuses) && u.statuses.length)
)

/**
 * 单位堆叠段：优先用后端下发的每单位四状态计数（u.statuses）；
 * 缺失时只用能确定的两段（已完成 done / 在办 notices-done），不猜数字。
 */
function unitSegments(u) {
  if (Array.isArray(u.statuses) && u.statuses.length) {
    return STATUS_META.map((meta) => {
      const hit = u.statuses.find((s) => s.status === meta.status)
      return { status: meta.status, text: meta.text, color: meta.color, count: num(hit?.count) }
    })
  }
  const notices = num(u.notices)
  const done = num(u.done)
  return [
    { status: 'DONE', text: '已完成', color: COLORS.done, count: done },
    { status: 'OPEN', text: '在办', color: COLORS.openSeg, count: Math.max(0, notices - done) }
  ]
}

const workTypeRows = computed(() =>
  WT_META.map((meta) => {
    const hit = (Array.isArray(data.value?.byWorkType) ? data.value.byWorkType : []).find(
      (w) => w.workType === meta.workType
    )
    const notices = num(hit?.notices)
    const complete = num(hit?.complete)
    return { ...meta, notices, complete, rate: rate(complete, notices) }
  })
)

const ringDash = computed(() => {
  const r = clamp01(totals.value.completeRate)
  return `${(RING_C * r).toFixed(2)} ${(RING_C * (1 - r)).toFixed(2)}`
})
function miniDash(r) {
  const v = clamp01(r)
  return `${(MINI_C * v).toFixed(2)} ${(MINI_C * (1 - v)).toFixed(2)}`
}

const isEmpty = computed(() => !!data.value && num(data.value.totals?.notices) === 0)
const scopeText = computed(() => {
  const s = data.value?.scope
  if (!s) return '领导专属 · 图表化态势'
  return s.campLevel ? '范围：全部单位' : `范围：${s.orgName || '本单位'}`
})
const scopeSubText = computed(() => {
  const s = data.value?.scope
  if (!s) return '范围内全部通知'
  return s.campLevel ? '中心级领导可见全部单位' : `仅统计接收单位含 ${s.orgName || '本单位'} 的通知`
})

function daysText(u) {
  if (u?.daysLeft === null || u?.daysLeft === undefined) return '—'
  const d = num(u.daysLeft)
  return u.overdue ? `已逾期 ${Math.abs(d)} 天` : `还剩 ${d} 天`
}

function toggleUnit(u) {
  expandedUnit.value = expandedUnit.value === u.orgId ? null : u.orgId
}
function toggleCat(c) {
  expandedCat.value = expandedCat.value === c.category ? null : c.category
}
/** 下钻只跳详情（：不给列表页加筛选参数） */
function openNotice(id) {
  if (id === null || id === undefined || id === '') return
  router.push(`/notices/${id}`)
}

async function load() {
  loading.value = true
  errMsg.value = ''
  try {
    data.value = (await noticeApi.dashboard()) || null
  } catch (e) {
    data.value = null
    errMsg.value = e?.message || '通知态势加载失败'
  } finally {
    loading.value = false
  }
}

// 进入页面自动拉一次，不做定时轮询
onMounted(load)
</script>

<style scoped>
.card {
  border-radius: var(--card-radius);
}

.bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 14px;
}

.bar-left {
  display: flex;
  align-items: baseline;
  gap: 12px;
  flex-wrap: wrap;
}

.alert {
  margin-bottom: 14px;
}

.body {
  min-height: 240px;
}

/* ——— 空态 ——— */
.empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 12px;
  padding: 64px 0;
}

.empty-icon {
  width: 96px;
  height: 96px;
}

.empty-text {
  font-size: 19px;
  color: #7a8290;
}

/* ——— ① 数字卡 ——— */
.stats {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
}

.stat {
  background: var(--brand-soft);
  border: 1px solid #dbe6f1;
  border-radius: var(--card-radius);
  padding: 14px 16px 16px;
}

.stat-label {
  font-size: 17px;
  color: #4a6b8a;
}

.stat-value {
  font-size: 34px;
  font-weight: 700;
  line-height: 1.2;
  color: var(--brand);
  font-feature-settings: 'tnum';
}

.stat-value.big {
  font-size: 38px;
}

.stat-value.danger {
  color: var(--tag-overdue-bg);
}

.stat-sub {
  margin-top: 4px;
  font-size: 16px;
  color: #7a8290;
}

/* ——— 区块通用 ——— */
.block {
  margin-top: 22px;
  padding-top: 18px;
  border-top: 1px solid #eef2f7;
}

/* ——— ② 环形图 ——— */
.ring-wrap {
  display: flex;
  align-items: center;
  gap: 36px;
  flex-wrap: wrap;
}

.ring {
  width: 200px;
  height: 200px;
  flex: 0 0 auto;
}

.ring-pct {
  font-size: 30px;
  font-weight: 700;
  fill: var(--brand);
}

.ring-sub {
  font-size: 17px;
  fill: #7a8290;
}

.ring-legend {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.lg {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 17px;
  color: #2b3b4b;
}

.lg b {
  color: var(--brand);
}

.dot {
  width: 12px;
  height: 12px;
  border-radius: 3px;
  display: inline-block;
}

.dot-done {
  background: #1a7f45;
}

.dot-open {
  background: #e3eaf2;
  border: 1px solid #c8d8e6;
}

.dot-over {
  background: var(--tag-overdue-bg);
}

/* ——— ③④ 行式横条 ——— */
.legend {
  display: flex;
  gap: 18px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}

.unit-rows {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.row-head {
  display: grid;
  grid-template-columns: 116px 84px minmax(120px, 1fr) 84px 92px 64px;
  align-items: center;
  gap: 12px;
  width: 100%;
  border: 1px solid transparent;
  border-radius: 8px;
  background: #fff;
  padding: 8px 10px;
  cursor: pointer;
  text-align: left;
  font: inherit;
  color: #2b3b4b;
}

.row-head:hover {
  background: var(--brand-soft);
  border-color: #dbe6f1;
}

.row-name {
  font-size: 18px;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.row-count,
.row-count2 {
  font-size: 16px;
  color: #7a8290;
  font-feature-settings: 'tnum';
}

.row-rate {
  font-size: 18px;
  font-weight: 700;
  color: var(--brand);
  font-feature-settings: 'tnum';
  text-align: right;
}

.caret {
  font-size: 16px;
  color: #4a6b8a;
  text-align: right;
}

.stack {
  display: flex;
  height: 22px;
  border-radius: 6px;
  overflow: hidden;
  background: #eef2f7;
}

.stack.single .seg {
  height: 100%;
}

.seg {
  display: flex;
  align-items: center;
  justify-content: center;
  height: 100%;
  min-width: 0;
}

.seg-num {
  font-size: 16px;
  color: #fff;
  font-feature-settings: 'tnum';
}

/* ——— 下钻明细 ——— */
.drill {
  margin: 4px 0 10px 116px;
  padding: 10px 12px;
  background: #f8fafc;
  border: 1px solid #eef2f7;
  border-radius: 8px;
}

.drill-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.drill-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 6px 8px;
  border-radius: 6px;
  cursor: pointer;
}

.drill-item:hover {
  background: var(--brand-soft);
}

.di-title {
  font-size: 17px;
  color: #1f2329;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.di-tags {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  flex: 0 0 auto;
}

.tag {
  font-size: 16px;
  padding: 1px 8px;
  border-radius: 4px;
}

.tag-done {
  background: var(--tag-done-bg);
  color: var(--tag-done-fg);
}

.tag-run {
  background: var(--tag-run-bg);
  color: var(--tag-run-fg);
}

.tag-over {
  background: var(--tag-overdue-bg);
  color: var(--tag-overdue-fg);
}

.di-units {
  font-size: 16px;
  color: #7a8290;
  font-feature-settings: 'tnum';
}

.drill-empty {
  font-size: 17px;
  color: #7a8290;
  padding: 6px 2px;
}

.drill-more {
  margin-top: 8px;
  font-size: 16px;
  color: #4a6b8a;
}

/* ——— ⑤ 长期 / 短期 ——— */
.wt {
  display: flex;
  gap: 48px;
  flex-wrap: wrap;
}

.wt-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
}

.ring.mini {
  width: 132px;
  height: 132px;
}

.mini-pct {
  font-size: 21px;
  font-weight: 700;
  fill: var(--brand);
}

.mini-sub {
  font-size: 16px;
  fill: #7a8290;
}

.wt-label {
  font-size: 19px;
  font-weight: 600;
  color: #1f2329;
}

.wt-sub {
  font-size: 16px;
  color: #7a8290;
}

/* ——— ⑥ TOP5 ——— */
.urgent {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.urgent-item {
  display: grid;
  grid-template-columns: 32px minmax(160px, 1fr) 90px 190px 130px;
  align-items: center;
  gap: 12px;
  padding: 8px 10px;
  border-radius: 8px;
  cursor: pointer;
}

.urgent-item:hover {
  background: var(--brand-soft);
}

.ur-rank {
  width: 26px;
  height: 26px;
  line-height: 26px;
  text-align: center;
  border-radius: 50%;
  background: var(--brand);
  color: #fff;
  font-size: 16px;
}

.ur-title {
  font-size: 18px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ur-cat {
  font-size: 16px;
  color: #4a6b8a;
}

.ur-time {
  font-size: 16px;
  color: #7a8290;
  font-feature-settings: 'tnum';
  white-space: nowrap;
}

.ur-days {
  font-size: 17px;
  color: #4a6b8a;
  text-align: right;
  font-feature-settings: 'tnum';
}

.ur-days.danger {
  color: var(--tag-overdue-bg);
  font-weight: 700;
}

@media (max-width: 1100px) {
  .stats {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .row-head {
    grid-template-columns: 96px 70px minmax(80px, 1fr) 76px 80px 56px;
    gap: 8px;
  }
  .drill {
    margin-left: 0;
  }
  .urgent-item {
    grid-template-columns: 32px minmax(120px, 1fr) 130px;
  }
  .ur-cat,
  .ur-time {
    display: none;
  }
}
</style>
