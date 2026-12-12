<template>
  <AppLayout>
    <div class="page-wrap">
      <el-card shadow="never" v-loading="loading">
        <template #header>
          <div class="head">
            <div class="head-left">
              <el-button @click="back">← 返回列表</el-button>
              <span class="head-title">{{ detail?.title || '通知详情' }}</span>
            </div>
            <div class="head-ops" data-testid="detail-head-ops">
              <!-- 第 25.4 / 25.5 节：置顶与提醒都是「按账号」的，任何能看到该通知的人都能操作。
                   访客一律只读 —— 置顶、设置提醒同样禁止，按钮直接隐藏。 -->
              <template v-if="!auth.isVisitor">
                <el-button :type="detail?.pinned ? 'warning' : 'default'" :loading="pinBusy" @click="togglePin">
                  {{ detail?.pinned ? '取消置顶' : '置顶' }}
                </el-button>
                <el-button :loading="reminderBusy" @click="openReminder">设置提醒</el-button>
                <template v-if="remindAt">
                  <el-button type="danger" plain :loading="reminderBusy" @click="cancelReminder">取消提醒</el-button>
                </template>
              </template>
              <template v-if="canEdit">
                <el-button @click="goEdit">编辑</el-button>
                <el-button type="danger" plain @click="doDelete">删除</el-button>
              </template>
              <el-button v-if="canRemind" type="warning" plain @click="openRemind">提醒下级</el-button>
              <template v-if="canComplete">
                <el-button v-if="!detail?.complete" type="success" :loading="busy" @click="doComplete">已完成</el-button>
                <el-button v-else type="warning" :loading="busy" @click="doUncomplete">撤回完成</el-button>
              </template>
              <template v-if="auth.isUnit">
                <el-button v-if="canAccept" type="primary" :loading="busy" @click="doAccept">受理</el-button>
                <el-button v-else-if="canUnitComplete" type="success" :loading="busy" @click="doUnitComplete">完成本单位</el-button>
                <el-button v-else-if="myStatus === 'DONE'" type="warning" :loading="busy" @click="doUnitUncomplete">撤回本单位完成</el-button>
              </template>
            </div>
          </div>
        </template>

        <el-alert
          v-if="detail?.workTypeChanged"
          class="type-change"
          type="warning"
          show-icon
          :closable="true"
          @close="ackTypeChange"
          title="这条通知的归类（长期/短期）已自动变化"
        >
          <span>系统按当前有效时间节点重算后判定为「{{ workTypeText(detail.workType) }}」，请确认。</span>
          <el-button link type="primary" @click="ackTypeChange">知道了</el-button>
        </el-alert>

        <div class="meta">
          <span v-if="detail?.complete" class="tag-done">已完成</span>
          <span :class="detail?.workType === 'LONG' ? 'tag-long' : 'tag-short'">{{ workTypeText(detail?.workType) }}</span>
          <span class="tag-run">{{ subTypeText(detail?.workTypeSub) }}</span>
          <span class="tag-run">{{ detail?.category || '未分类' }}</span>
          <span v-if="detail?.redFlag" class="tag-overdue">3 天内 / 已逾期，需关注</span>
          <span v-if="detail?.overdue" class="tag-overdue">已逾期</span>
          <span v-if="detail?.pinned" class="tag-pin">已置顶</span>
          <span v-if="remindAt" class="tag-remind">提醒时间：{{ remindAt }}</span>
        </div>

        <!-- 已有提醒时明确显示时间，并可当场取消 -->
        <el-alert v-if="remindAt" class="remind-alert" type="info" :closable="false" show-icon>
          <template #title>
            提醒时间：<b class="remind-at">{{ remindAt }}</b>（到点后系统会弹出「值班提醒」）
            <el-button v-if="!auth.isVisitor" link type="danger" @click="cancelReminder">取消提醒</el-button>
          </template>
        </el-alert>

        <el-descriptions :column="4" border class="desc">
          <el-descriptions-item label="通知日期">{{ formatDate(detail?.noticeDate) }}</el-descriptions-item>
          <el-descriptions-item label="录入时间">{{ formatDateTime(detail?.createdAt) }}</el-descriptions-item>
          <el-descriptions-item label="当前有效节点">{{ formatDateTime(detail?.activeNodeTime) }}</el-descriptions-item>
          <el-descriptions-item label="时间节点数">{{ detail?.nodeCount ?? 0 }}</el-descriptions-item>
          <el-descriptions-item label="单位汇总" :span="4">{{ detail?.unitSummary || '—' }}</el-descriptions-item>
        </el-descriptions>

        <div class="section">
          <div class="section-title">
            通知正文
            <!-- 只有特别长的正文才出现折叠控件，短通知不占版面 -->
            <span v-if="bodyLong" class="hint">
              （正文较长，{{ bodyExpanded ? '已展开' : '已折叠，可在框内上下滚动查看' }}）
            </span>
          </div>
          <div
            ref="bodyBox"
            class="body-box"
            :class="{ 'is-clamped': bodyLong && !bodyExpanded }"
            data-testid="notice-body-box"
          >
            <div ref="bodyInner" class="pre-wrap body-text">
              <TimeText :text="detail?.content || '（无正文）'" />
            </div>
          </div>
          <div v-if="bodyLong" class="body-actions">
            <el-button link type="primary" data-testid="body-toggle" @click="toggleBody">
              {{ bodyExpanded ? '折叠正文 ▲' : '展开全文 ▼' }}
            </el-button>
          </div>
        </div>

        <div class="section">
          <div class="section-title">
            时间节点
            <span class="hint">（节点完成是全局的，任何人勾选对所有人生效）</span>
          </div>
          <div v-if="!nodes.length" class="muted">无时间节点</div>
          <div v-for="n in nodes" :key="n.id" class="node-item">
            <!-- 节点完成是写操作，访客只读（勾选框可见但禁用） -->
            <el-checkbox :model-value="!!n.done" :disabled="busy || auth.isVisitor" @change="toggleNode(n)">
              <span :class="['node-time', { 'node-red': isNodeRed(n, detail) }]">{{ formatDateTime(n.nodeTime) }}</span>
              <span v-if="n.label" class="node-label">· {{ n.label }}</span>
            </el-checkbox>
            <span v-if="n.done" class="tag-done">已完成</span>
          </div>
        </div>

        <!-- 第 55.7 / 57.1 节：原「备注」两处与「批示」区合并为一个「批注」区。
             起后端把 notice.note 合成为 annotations 里的一条普通批注（isNote: true，作者＝录入人），
             所以这里只渲染按级别分组的 annotations，不再单独渲染 note、也不出现任何额外汇总行。 -->
        <div class="section annotation-section" data-testid="annotation-section">
          <div class="section-title">
            批注
            <span class="hint">（所有批注全员可见：中心级 / 部门级 / 技术组都会出现在这里；每个账号一条，再写即覆盖自己那条）</span>
          </div>

          <div v-if="annotationGroups.length" class="annotation-list" data-testid="annotation-list">
            <div
              v-for="g in annotationGroups"
              :key="g.level"
              class="annotation-group"
              :data-testid="`annotation-group-${g.level}`"
            >
              <div class="annotation-level" data-testid="annotation-level">{{ g.text }}</div>
              <div v-for="a in g.rows" :key="a.key" class="annotation-row" :class="{ mine: a.mine }">
                <div class="annotation-head">
                  <span v-if="a.name" class="annotation-who" data-testid="annotation-who">{{ a.name }}</span>
                  <span v-if="a.mine" class="annotation-self">（我）</span>
                  <span v-if="a.time" class="annotation-time">{{ a.time }}</span>
                </div>
                <div class="annotation-content">{{ a.content }}</div>
              </div>
            </div>
          </div>
          <div v-else class="muted annotation-empty" data-testid="annotation-empty">还没有批注</div>

          <div class="annotation-edit">
            <!-- 三种角色共用一个输入框，统一调 PUT /notices/{id}/annotation，
                 后端按角色分流（中心级写 notice.note，其他写自己那条 annotation）；空内容＝清空 / 删除自己那条 -->
            <el-input
              v-model="annotationDraft"
              type="textarea"
              :rows="12"
              class="annotation-input"
              maxlength="2000"
              show-word-limit
              resize="vertical"
              :placeholder="annotationPlaceholder"
              data-testid="annotation-input"
            />
            <div class="annotation-actions">
              <el-button type="primary" :loading="annotationBusy" data-testid="annotation-save" @click="saveAnnotation">
                保存批注
              </el-button>
              <span class="hint">{{ annotationHint }}</span>
            </div>
          </div>
        </div>

        <!-- 催办记录（只读）。§63 把「催办」按钮搬到列表后，
             这里保留只读展示 —— 否则下级只能在列表看到「已催办 N 次」却读不到领导催了什么。
             可见范围由后端 visibleToViewer 决定：中心级催办全员可见，部门/技术组催办仅本单位可见。 -->
        <div v-if="urges.length" class="section urge-section" data-testid="urge-section">
          <div class="section-title">
            催办
            <span class="hint">（领导催办留痕，只读；催办入口在通知列表）</span>
          </div>
          <div class="urge-list" data-testid="urge-list">
            <div
              v-for="(u, i) in urges"
              :key="`${u.userId}-${u.createdAt}-${i}`"
              class="urge-row"
              data-testid="urge-row"
            >
              <div class="urge-head">
                <span class="urge-who" data-testid="urge-who">{{ u.displayName }}</span>
                <span class="urge-level">{{ u.levelText || '' }}</span>
                <span class="urge-time">{{ formatDateTime(u.createdAt) }}</span>
              </div>
              <div v-if="u.content" class="urge-content">{{ u.content }}</div>
            </div>
          </div>
        </div>


        <div class="section">
          <div class="section-title">各单位状态</div>
          <el-table :data="units" border size="default" empty-text="无接收单位">
            <el-table-column label="单位" min-width="160">
              <template #default="{ row }">{{ row.orgName }}</template>
            </el-table-column>
            <el-table-column label="状态" width="140">
              <template #default="{ row }">
                <span :class="statusClass(row.status)">{{ row.statusText || row.status }}</span>
              </template>
            </el-table-column>
            <el-table-column label="状态码" width="140">
              <template #default="{ row }"><span class="muted">{{ row.status }}</span></template>
            </el-table-column>
            <el-table-column label="备注" min-width="180">
              <template #default="{ row }">
                <span v-if="auth.isUnit && row.orgId === auth.orgId" class="hint">本单位</span>
                <span v-else class="muted">—</span>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </el-card>


      <el-dialog v-model="remindVisible" title="提醒下级" width="560px">
        <div class="hint" style="margin-bottom: 10px">
          勾选要提醒的单位；不勾选 = 全部接收单位。被提醒的单位下次加载列表时会置顶并标黄一次。
        </div>
        <el-checkbox-group v-model="remindOrgIds">
          <el-checkbox v-for="u in units" :key="u.orgId" :value="u.orgId">
            {{ u.orgName }}（{{ u.statusText }}）
          </el-checkbox>
        </el-checkbox-group>
        <template #footer>
          <el-button @click="remindVisible = false">取消</el-button>
          <el-button type="primary" :loading="busy" @click="doRemind">发送提醒</el-button>
        </template>
      </el-dialog>

      <!-- 设置提醒（按账号，到点弹窗；格式 YYYY-MM-DD HH:mm） -->
      <el-dialog v-model="reminderVisible" title="设置提醒" width="480px">
        <div class="hint" style="margin-bottom: 10px">
          到点后系统会弹出「值班提醒」：该处理通知了。提醒只对你自己生效。
        </div>
        <el-date-picker
          v-model="reminderDraft"
          type="datetime"
          value-format="YYYY-MM-DD HH:mm"
          format="YYYY-MM-DD HH:mm"
          placeholder="选择提醒时间（YYYY-MM-DD HH:mm）"
          :clearable="false"
          style="width: 100%"
        />
        <template #footer>
          <el-button @click="reminderVisible = false">取消</el-button>
          <el-button type="primary" :loading="reminderBusy" @click="doSetReminder">保存提醒</el-button>
        </template>
      </el-dialog>
    </div>
  </AppLayout>
</template>

<script setup>
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import AppLayout from '../components/AppLayout.vue'
import TimeText from '../components/TimeText.vue'
import { noticeApi } from '../api/index.js'
import { useAuthStore } from '../stores/auth.js'
import { formatDate, formatDateTime } from '../utils/time.js'
import { isNodeRed } from '../utils/nodeRed.js'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()

const detail = ref(null)
const loading = ref(false)
const busy = ref(false)
const remindVisible = ref(false)
const remindOrgIds = ref([])

// —— 第 25.4 / 25.5 节：置顶 / 提醒（都按账号，前端不传 userId） ———
// 备注（remark）已并入「批注」，前端不再有独立的备注状态
const pinBusy = ref(false)
const reminderVisible = ref(false)
const reminderDraft = ref('')
const reminderBusy = ref(false)
/**
 * 后端详情当前不回 remindAt（只在 PUT/DELETE 的返回里给），所以：
 *   1) 本次设置后先用 localRemindAt 兜底，提示不会立刻消失；
 *   2) 再按 (账号, 通知) 存一份 localStorage，刷新页面后仍能显示「提醒时间」。
 * 后端把 remindAt 加进详情后，这两层会自动让位（服务端值优先）。
 */
const localRemindAt = ref('')
function reminderCacheKey() {
  return `duty_reminder_${myUserId.value ?? 0}_${route.params.id}`
}
function readCachedRemindAt() {
  try {
    return localStorage.getItem(reminderCacheKey()) || ''
  } catch (e) {
    return ''
  }
}
function writeCachedRemindAt(v) {
  try {
    if (v) localStorage.setItem(reminderCacheKey(), v)
    else localStorage.removeItem(reminderCacheKey())
  } catch (e) {
    /* 隐私模式下 localStorage 可能不可写，忽略即可 */
  }
}

const remindAt = computed(() => detail.value?.remindAt || detail.value?.reminderAt || localRemindAt.value)
const myUserId = computed(() => auth.user?.id ?? null)

function isMine(r) {
  return myUserId.value !== null && myUserId.value !== undefined && Number(r.userId) === Number(myUserId.value)
}

// ——— 批注（中心级＝detail.note，其他＝detail.annotations；一个输入框按角色分流） ———
const annotationDraft = ref('')
const annotationBusy = ref(false)

/** 中心级写入口：ADMIN / HQ 写的是 notice.note */
const campLevel = computed(() => auth.isAdmin || auth.isCamp)

/** 展示顺序：中心级 → 部门级 → 技术组 */
const ANNOTATION_LEVELS = [
  { level: 'HQ', text: '中心级' },
  { level: 'DEPT', text: '部门级' },
  { level: 'TECH', text: '技术组' }
]

/**
 * 空内容一律不渲染。
 * 口径：后端**不再**排除 level=HQ 的批注行（中心级领导写的就是这种），归入中心级组；
 * 历史上 曾要求排除，那种口径下中心属领导写的批示会凭空消失，故前端按「不丢用例」实现。
 */
const otherAnnotations = computed(() =>
  (Array.isArray(detail.value?.annotations) ? detail.value.annotations : []).filter(
    (a) => a && String(a.content == null ? '' : a.content).trim() !== ''
  )
)

/** 组内行只带 姓名 / 内容 / 时间 / 是否自己那条，级别与单位由组标题承载 */
const annotationGroups = computed(() => {
  const groups = ANNOTATION_LEVELS.map((l) => ({ level: l.level, text: l.text, rows: [] }))
  const byLevel = {}
  groups.forEach((g) => {
    byLevel[g.level] = g
  })
  //：录入人写的那条已由后端合成进 annotations（isNote: true），因此中心级组＝level=HQ 的行，
  // 与其他人写的批注格式完全一致（姓名 + 内容 + 时间），前端不再有任何单独的 note 渲染分支。
  otherAnnotations.value.forEach((a) => {
    const g = byLevel[a.level] || byLevel.DEPT
    g.rows.push({
      // key 带 isNote 后缀：合成的那条与作者自己的批注可能是同一 userId、同一级别
      key: `${g.level}-${a.userId}${a.isNote ? '-note' : ''}`,
      name: annotationWho(a),
      content: String(a.content).trim(),
      time: formatDateTime(a.updatedAt || a.createdAt),
      mine: isMine(a)
    })
  })
  return groups.filter((g) => g.rows.length)
})

/** 行内只显示姓名，不拼「级别 · 单位」前缀 */
function annotationWho(a) {
  return a?.displayName || ''
}

/**：按角色给不同 placeholder（中心级 / 部门·技术组 / 领导） */
const annotationPlaceholder = computed(() => {
  if (campLevel.value) return '更新中心级批注（留空保存＝清空）'
  if (auth.isVisitor) return '填写批示（留空保存＝删除自己那条）'
  return '以自己的名义写批注（留空保存＝删除自己那条）'
})

const annotationHint = computed(() =>
  campLevel.value ? '一条中心级批注，所有人可见' : '只能改自己那条，别人的只读'
)

/**：催办记录（只读）。后端已按可见性过滤并倒序下发，这里再排一次兜底。 */
const urges = computed(() =>
  (Array.isArray(detail.value?.urges) ? detail.value.urges : [])
    .slice()
    .sort((a, b) => String(b?.createdAt || '').localeCompare(String(a?.createdAt || '')))
)

/** 接口没上线时给一句人话，不把 axios 的英文原文甩给用户 */
function friendly(e, fallback) {
  if (e?.status === 404 || e?.code === 404) return `${fallback}：接口暂不可用（后端可能尚未部署）`
  return `${fallback}：${e?.message || '未知错误'}`
}

const units = computed(() => detail.value?.units || [])
const nodes = computed(() => detail.value?.nodes || [])

// 访客（GUEST）一律没有「编辑 / 删除 / 提醒下级 / 完成 / 撤回」，
// 不依赖后端 canEdit/canRemind/canComplete 是否已下发该角色（后端同样返回 403，这里是双保险）。
const canEdit = computed(
  () => !auth.isVisitor && (detail.value?.canEdit === undefined ? auth.canManageNotices : !!detail.value.canEdit)
)
const canRemind = computed(
  () => !auth.isVisitor && (detail.value?.canRemind === undefined ? auth.canManageNotices : !!detail.value.canRemind)
)
const canComplete = computed(
  () => !auth.isVisitor && (detail.value?.canComplete === undefined ? auth.canManageNotices : !!detail.value.canComplete)
)

const myUnit = computed(() => units.value.find((u) => u.orgId === auth.orgId) || null)
const myStatus = computed(() => myUnit.value?.status || '')
const canAccept = computed(() => auth.isUnit && ['UNVIEWED', 'VIEWED'].includes(myStatus.value))
const canUnitComplete = computed(() => auth.isUnit && myStatus.value === 'ACCEPTED')

function workTypeText(t) {
  return t === 'LONG' ? '长期' : t === 'SHORT' ? '短期' : '—'
}
function subTypeText(t) {
  return { FAR_SINGLE: '远期单节点', MULTI: '多节点', NONE: '无节点' }[t] || '—'
}
/** 状态标签统一配色（增补 11.2）：未查看灰蓝 / 已查看青 / 已受理蓝 / 已完成绿 */
function statusClass(status) {
  return (
    { UNVIEWED: 'tag-run', VIEWED: 'tag-viewed', ACCEPTED: 'tag-long', DONE: 'tag-done' }[status] || 'tag-run'
  )
}


/* ——— 正文折叠：仅当正文渲染高度超过可视区一半时才出现（短通知不打扰） ——— */
const bodyBox = ref(null)
const bodyInner = ref(null)
const bodyLong = ref(false)
const bodyExpanded = ref(false)
/** 折叠高度上限：可视区的一半，超过就折叠并给右侧滚动条 */
const BODY_CLAMP_RATIO = 0.5
const bodyClampPx = ref(420)

function measureBody() {
  const inner = bodyInner.value
  const box = bodyBox.value
  if (!inner || !box) { bodyLong.value = false; return }
  const vh = window.innerHeight || 800
  const limit = Math.round(vh * BODY_CLAMP_RATIO)
  bodyClampPx.value = limit
  // 先把折叠态解除，量到真实内容高度，再决定是否折叠
  const wasClamped = box.classList.contains('is-clamped')
  if (wasClamped) box.classList.remove('is-clamped')
  const h = inner.getBoundingClientRect().height
  if (wasClamped) box.classList.add('is-clamped')
  bodyLong.value = h > limit
  if (!bodyLong.value) bodyExpanded.value = false
}

function toggleBody() {
  bodyExpanded.value = !bodyExpanded.value
}

function onBodyResize() { measureBody() }

async function load() {
  loading.value = true
  try {
    detail.value = await noticeApi.detail(route.params.id)
    // 中心级回填 notice.note；其他角色回填自己那条 annotation
    if (campLevel.value) {
      annotationDraft.value = detail.value?.note || ''
    } else {
      // 回填「自己那条批注」：跳过 isNote 的合成行（录入人的 note 不是本账号可写的批注行）
      const mineAnnotation = (detail.value?.annotations || []).find((a) => isMine(a) && !a?.isNote)
      annotationDraft.value = mineAnnotation?.content || ''
    }
    // 提醒：服务端给了就以服务端为准并清掉本地缓存；没给则用本地缓存兜底
    const serverRemindAt = detail.value?.remindAt || detail.value?.reminderAt || ''
    if (serverRemindAt) {
      localRemindAt.value = ''
      writeCachedRemindAt('')
    } else if (!localRemindAt.value) {
      localRemindAt.value = readCachedRemindAt()
    }
  } catch (e) {
    ElMessage.error(e?.message || '加载通知详情失败')
  } finally {
    loading.value = false
  }
}

function back() {
  router.push('/notices')
}
function goEdit() {
  router.push(`/notices/${route.params.id}/edit`)
}

async function toggleNode(node) {
  busy.value = true
  try {
    if (node.done) await noticeApi.nodeUndo(route.params.id, node.id)
    else await noticeApi.nodeDone(route.params.id, node.id)
    // 多节点通知里勾单个节点，用 toast 明确「整条仍未完成」，不阻断操作
    if (!node.done && nodes.value.length >= 2) ElMessage.info('仅完成该节点，整条通知仍未完成')
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '操作失败')
  } finally {
    busy.value = false
  }
}

async function ackTypeChange() {
  try {
    await noticeApi.ackTypeChange(route.params.id)
    if (detail.value) detail.value.workTypeChanged = false
  } catch (e) {
    ElMessage.error(e?.message || '操作失败')
  }
}

async function doDelete() {
  try {
    await ElMessageBox.confirm(
      `确认把「${detail.value?.title}」放入回收站？\n放入回收站，3 天后自动清除，期间可在回收站恢复。`,
      '删除通知',
      { confirmButtonText: '确认删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch (e) {
    return
  }
  busy.value = true
  try {
    await noticeApi.remove(route.params.id)
    ElMessage.success('已放入回收站，3 天内可在回收站恢复')
    router.replace('/notices')
  } catch (e) {
    ElMessage.error(e?.message || '删除失败')
  } finally {
    busy.value = false
  }
}

/* 置顶 / 取消置顶（按账号，只影响自己列表里的排序） */
async function togglePin() {
  if (pinBusy.value) return
  pinBusy.value = true
  try {
    if (detail.value?.pinned) {
      await noticeApi.unpin(route.params.id)
      if (detail.value) detail.value.pinned = false
      ElMessage.success('已取消置顶')
    } else {
      await noticeApi.pin(route.params.id)
      if (detail.value) detail.value.pinned = true
      ElMessage.success('已置顶，列表里会排在最前面')
    }
  } catch (e) {
    ElMessage.error(friendly(e, detail.value?.pinned ? '取消置顶失败' : '置顶失败'))
  } finally {
    pinBusy.value = false
  }
}

/* 只写自己那条备注；留空保存＝删除自己那条 */
async function saveAnnotation() {
  if (annotationBusy.value) return
  const content = annotationDraft.value.trim()
  //：空内容不是错误 —— 中心级清空 notice.note，其他角色删除自己那条，因此不做非空拦截
  annotationBusy.value = true
  try {
    await noticeApi.saveAnnotation(route.params.id, content)
    if (campLevel.value) ElMessage.success(content ? '中心级批注已保存' : '已清空中心级批注')
    else ElMessage.success(content ? '批注已保存' : '已删除自己那条批注')
    await load()
  } catch (e) {
    ElMessage.error(friendly(e, '批注保存失败'))
  } finally {
    annotationBusy.value = false
  }
}

/* 设置提醒（YYYY-MM-DD HH:mm），到点由 ReminderWatcher 弹窗 */
function pad2(n) {
  return String(n).padStart(2, '0')
}
function defaultReminderValue() {
  const d = new Date(Date.now() + 5 * 60000)
  return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())} ${pad2(d.getHours())}:${pad2(d.getMinutes())}`
}
function openReminder() {
  reminderDraft.value = remindAt.value || defaultReminderValue()
  reminderVisible.value = true
}

async function doSetReminder() {
  if (reminderBusy.value) return
  if (!reminderDraft.value) {
    ElMessage.warning('请选择提醒时间')
    return
  }
  reminderBusy.value = true
  try {
    await noticeApi.setReminder(route.params.id, reminderDraft.value)
    localRemindAt.value = reminderDraft.value
    writeCachedRemindAt(reminderDraft.value)
    reminderVisible.value = false
    ElMessage.success(`已设置提醒：${reminderDraft.value}`)
    await load()
  } catch (e) {
    ElMessage.error(friendly(e, '设置提醒失败'))
  } finally {
    reminderBusy.value = false
  }
}

async function cancelReminder() {
  if (reminderBusy.value) return
  reminderBusy.value = true
  try {
    await noticeApi.cancelReminder(route.params.id)
    localRemindAt.value = ''
    writeCachedRemindAt('')
    if (detail.value) {
      detail.value.remindAt = null
      detail.value.reminderAt = null
    }
    ElMessage.success('已取消提醒')
    await load()
  } catch (e) {
    ElMessage.error(friendly(e, '取消提醒失败'))
  } finally {
    reminderBusy.value = false
  }
}

function openRemind() {
  remindOrgIds.value = []
  remindVisible.value = true
}

async function doRemind() {
  busy.value = true
  try {
    await noticeApi.remind(route.params.id, remindOrgIds.value.slice())
    remindVisible.value = false
    ElMessage.success('已提醒')
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '提醒失败')
  } finally {
    busy.value = false
  }
}

async function doComplete() {
  try {
    await ElMessageBox.confirm('确认整条已完成？所有节点置完成、所有单位置已完成。', '整条已完成', {
      confirmButtonText: '确认',
      cancelButtonText: '取消',
      type: 'warning'
    })
  } catch (e) {
    return
  }
  // 多节点通知「整条完成」前再多一道确认（nodeCount ≤ 1 保持原交互）
  const nodeCount = nodes.value.length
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
  busy.value = true
  try {
    await noticeApi.complete(route.params.id)
    await load()
    ElMessage.success('已置为整条已完成')
  } catch (e) {
    ElMessage.error(e?.message || '操作失败')
  } finally {
    busy.value = false
  }
}

async function doUncomplete() {
  try {
    await ElMessageBox.confirm('确认撤回完成？各单位状态回到已受理，节点完成状态不变。', '撤回完成', {
      confirmButtonText: '确认撤回',
      cancelButtonText: '取消',
      type: 'warning'
    })
  } catch (e) {
    return
  }
  busy.value = true
  try {
    await noticeApi.uncomplete(route.params.id)
    await load()
    ElMessage.success('已撤回')
  } catch (e) {
    ElMessage.error(e?.message || '操作失败')
  } finally {
    busy.value = false
  }
}

async function doAccept() {
  busy.value = true
  try {
    await noticeApi.accept(route.params.id)
    await load()
    ElMessage.success('已受理')
  } catch (e) {
    ElMessage.error(e?.message || '操作失败')
  } finally {
    busy.value = false
  }
}

async function doUnitComplete() {
  busy.value = true
  try {
    await noticeApi.unitComplete(route.params.id)
    await load()
    ElMessage.success('本单位已完成')
  } catch (e) {
    ElMessage.error(e?.message || '操作失败')
  } finally {
    busy.value = false
  }
}

async function doUnitUncomplete() {
  busy.value = true
  try {
    await noticeApi.unitUncomplete(route.params.id)
    await load()
    ElMessage.success('已撤回本单位完成')
  } catch (e) {
    ElMessage.error(e?.message || '操作失败')
  } finally {
    busy.value = false
  }
}

onMounted(async () => {
  await load()
  await nextTick()
  measureBody()
  window.addEventListener('resize', onBodyResize)
})

onUnmounted(() => {
  window.removeEventListener('resize', onBodyResize)
})

// 详情换了（切通知 / 刷新）就重新判断要不要折叠
watch(detail, async () => {
  bodyExpanded.value = false
  await nextTick()
  measureBody()
})
// 同一组件内切换 /notices/:id（浏览器前进后退、详情间跳转）也要重新拉数据
watch(
  () => route.params.id,
  (v) => {
    if (v) load()
  }
)
</script>

<style scoped>
.head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}

.head-left {
  display: flex;
  align-items: center;
  gap: 14px;
}

.head-title {
  font-size: 26px;
  font-weight: 700;
  line-height: 1.4;
}

.head-ops {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.type-change {
  margin-bottom: 14px;
}

.meta {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}

.desc {
  margin-bottom: 20px;
}

.section {
  margin-top: 22px;
}

.section-title {
  font-size: 21px;
  font-weight: 700;
  margin-bottom: 10px;
}

.body-box {
  position: relative;
}

/* 折叠态：限高到可视区一半，超出部分在框内上下滚动（右侧出现滚动条） */
.body-box.is-clamped {
  max-height: 50vh;
  overflow-y: auto;
  border-radius: 6px;
  /* 让滚动条在右侧可见、不压住文字 */
  scrollbar-gutter: stable;
}

.body-box.is-clamped .body-text {
  border: none;
  background: transparent;
  padding: 0;
}

.body-box.is-clamped::-webkit-scrollbar {
  width: 10px;
}

.body-box.is-clamped::-webkit-scrollbar-thumb {
  background: #c3ccd8;
  border-radius: 6px;
}

.body-box.is-clamped::-webkit-scrollbar-track {
  background: #f2f4f7;
  border-radius: 6px;
}

/* 底部渐隐提示：还有内容没看完 */
.body-box.is-clamped::after {
  content: '';
  position: sticky;
  bottom: 0;
  display: block;
  height: 26px;
  margin-top: -26px;
  background: linear-gradient(180deg, rgba(250, 250, 250, 0), #fafafa);
  pointer-events: none;
}

.body-actions {
  display: flex;
  justify-content: center;
  margin-top: 6px;
}

.body-actions :deep(.el-button) {
  font-size: 17px;
  font-weight: 600;
}

.body-text {
  background: #fafafa;
  border: 1px solid #ebeef5;
  border-radius: 6px;
  padding: 16px 18px;
  font-size: 19px;
  line-height: 1.85;
}


.node-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 0;
  border-bottom: 1px dashed #ebeef5;
}

.node-time {
  font-size: 19px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.node-label {
  color: #4e5969;
}

/* —— 第 25 节新增区块（字号一律 ≥16px，与全站字号体系一致） ——— */
.tag-remind {
  background: #eef4ff;
  color: #1f4e79;
  border: 1px solid #c9dcf6;
  border-radius: 999px;
  padding: 1px 12px;
  font-size: 16px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}

.remind-alert {
  margin-bottom: 18px;
  font-size: 17px;
}

.remind-at {
  font-variant-numeric: tabular-nums;
  font-size: 18px;
}

/* ——— 批注区（沿用原备注 / 批示区的视觉，不引新组件） ——— */
.annotation-list {
  border: 1px solid #ebeef5;
  border-radius: 8px;
  background: #fafbfc;
  padding: 6px 16px;
  margin-bottom: 12px;
}

.annotation-row {
  padding: 10px 2px;
  border-bottom: 1px dashed #ebeef5;
  font-size: 19px;
  line-height: 1.7;
  color: #1f2329;
}

.annotation-row:last-child {
  border-bottom: none;
}

/* 组标题：中心级 / 部门级 / 技术组（只为有内容的组渲染） */
.annotation-level {
  font-size: 17px;
  font-weight: 700;
  color: #8a94a6;
  letter-spacing: 1px;
  padding: 10px 2px 2px;
  border-bottom: 1px solid #ebeef5;
}

.annotation-group + .annotation-group .annotation-level {
  margin-top: 4px;
}

.annotation-row.mine {
  background: #fffbe6;
}

.annotation-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 4px;
}

.annotation-who {
  font-weight: 700;
  color: #1f4e79;
}

.annotation-self {
  color: #b25b00;
  font-size: 16px;
}

.annotation-time {
  margin-left: auto;
  color: #8a94a6;
  font-size: 16px;
  font-variant-numeric: tabular-nums;
}

.annotation-content {
  white-space: pre-wrap;
  word-break: break-word;
}

.annotation-empty {
  font-size: 17px;
  padding: 6px 2px 10px;
}

.annotation-edit {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

/* 批注输入框放大（行数在模板里给到 8 行） */
.annotation-input :deep(.el-textarea__inner) {
  font-size: 17px;
  line-height: 1.9;
  min-height: 300px;
  padding: 14px 16px;
}

.annotation-actions {
  display: flex;
  align-items: center;
  gap: 14px;
}

/* ———：催办记录（只读展示，视觉沿用批注区，不引新组件） ——— */
.urge-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.urge-row {
  padding: 10px 14px;
  background: #fff8e8;
  border: 1px solid #f0e0bd;
  border-left: 4px solid #e09a1b;
  border-radius: 8px;
}

.urge-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 4px;
}

.urge-who {
  font-size: 18px;
  font-weight: 700;
  color: #a8630a;
}

.urge-level {
  font-size: 16px;
  font-weight: 600;
  color: #8a5b00;
  background: #fbe9a8;
  border-radius: 999px;
  padding: 1px 9px;
}

.urge-time {
  font-size: 16px;
  color: #7a8290;
  margin-left: auto;
  font-variant-numeric: tabular-nums;
}

.urge-content {
  font-size: 19px;
  line-height: 1.8;
  color: #1f2329;
  white-space: pre-wrap;
  word-break: break-word;
}

</style>
