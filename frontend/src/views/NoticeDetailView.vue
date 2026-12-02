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
              <!-- 增补 v2 第 25.4 / 25.5 节：置顶与提醒都是「按账号」的，任何能看到该通知的人都能操作。
                   增补 v2 第 33.2 节：访客一律只读 —— 置顶、设置提醒同样禁止，按钮直接隐藏。 -->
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

        <!-- 增补 v2 第 25.5 节：已有提醒时明确显示时间，并可当场取消 -->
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
          <div class="section-title">通知正文</div>
          <div class="pre-wrap body-text"><TimeText :text="detail?.content || '（无正文）'" /></div>
        </div>

        <!-- 备注：正文之外的第二处自由文本，同样做时间标红（空备注不占位） -->
        <div v-if="detail?.note" class="section">
          <div class="section-title">备注</div>
          <div class="pre-wrap note-text"><TimeText :text="detail.note" /></div>
        </div>

        <div class="section">
          <div class="section-title">
            时间节点
            <span class="hint">（节点完成是全局的，任何人勾选对所有人生效）</span>
          </div>
          <div v-if="!nodes.length" class="muted">无时间节点</div>
          <div v-for="n in nodes" :key="n.id" class="node-item">
            <!-- 增补 v2 第 33.2 节：节点完成是写操作，访客只读（勾选框可见但禁用） -->
            <el-checkbox :model-value="!!n.done" :disabled="busy || auth.isVisitor" @change="toggleNode(n)">
              <span :class="['node-time', { 'node-red': isNodeRed(n, detail) }]">{{ formatDateTime(n.nodeTime) }}</span>
              <span v-if="n.label" class="node-label">· {{ n.label }}</span>
            </el-checkbox>
            <span v-if="n.done" class="tag-done">已完成</span>
          </div>
        </div>

        <!-- 增补 v2 第 25.2 节：备注区，每个账号各写一条，所有人可见；没填的不显示 -->
        <div class="section remark-section">
          <div class="section-title">
            备注
            <span class="hint">（每个账号各写一条，所有人可见；没填的不占位）</span>
          </div>
          <div v-if="visibleRemarks.length" class="remark-list">
            <div v-for="r in visibleRemarks" :key="r.userId" class="remark-row" :class="{ mine: isMine(r) }">
              <span class="remark-org">{{ r.orgName || r.displayName || '未知单位' }}：</span>
              <span class="remark-content">{{ r.content }}</span>
              <span v-if="isMine(r)" class="remark-self">（我）</span>
            </div>
          </div>
          <div v-else class="muted remark-empty">还没有人填写备注</div>

          <div class="remark-edit">
            <!-- 增补 v2 第 33.2 / 33.3 节：访客只读 —— 备注仍**可见**（上面列表照常展示），
                 但输入框与「保存备注」按钮隐藏，只留一句只读提示。 -->
            <template v-if="auth.isVisitor">
              <el-alert
                class="remark-readonly"
                type="info"
                :closable="false"
                show-icon
                title="访客账号为只读，仅可使用记事本"
                description="备注可以查看，但不能填写或修改（含自己那条）。"
                data-testid="remark-readonly"
              />
            </template>
            <template v-else>
              <el-input
                v-model="remarkDraft"
                type="textarea"
                :rows="3"
                maxlength="1000"
                show-word-limit
                resize="vertical"
                :placeholder="`以「${auth.orgName || auth.displayName || '本人'}」的身份填写备注（留空保存＝删除自己那条）`"
              />
              <div class="remark-actions">
                <el-button type="primary" :loading="remarkBusy" @click="saveRemark">保存备注</el-button>
                <span class="hint">只能改自己那条，别人的只读</span>
              </div>
            </template>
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

      <!-- 增补 v2 第 25.5 节：设置提醒（按账号，到点弹窗；格式 YYYY-MM-DD HH:mm） -->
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
import { computed, onMounted, ref, watch } from 'vue'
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

// ——— 增补 v2 第 25.2 / 25.4 / 25.5 节：备注 / 置顶 / 提醒（都按账号，前端不传 userId） ———
const remarkDraft = ref('')
const remarkBusy = ref(false)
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

/** 备注区：空白内容一律不显示（契约 25.2「没填的不显示」） */
const visibleRemarks = computed(() =>
  (Array.isArray(detail.value?.remarks) ? detail.value.remarks : []).filter(
    (r) => r && String(r.content == null ? '' : r.content).trim() !== ''
  )
)

/** 接口没上线时给一句人话，不把 axios 的英文原文甩给用户 */
function friendly(e, fallback) {
  if (e?.status === 404 || e?.code === 404) return `${fallback}：接口暂不可用（后端可能尚未部署）`
  return `${fallback}：${e?.message || '未知错误'}`
}

const units = computed(() => detail.value?.units || [])
const nodes = computed(() => detail.value?.nodes || [])

// 增补 v2 第 31.4 节：访客（GUEST）一律没有「编辑 / 删除 / 提醒下级 / 完成 / 撤回」，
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

async function load() {
  loading.value = true
  try {
    detail.value = await noticeApi.detail(route.params.id)
    // 自己那条备注回填到编辑框；别人的只读渲染在上方列表里
    const mine = (detail.value?.remarks || []).find(isMine)
    remarkDraft.value = mine?.content || ''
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
    // 增补 v2 第 18.4 节：多节点通知里勾单个节点，用 toast 明确「整条仍未完成」，不阻断操作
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

/* 增补 v2 第 25.4 节：置顶 / 取消置顶（按账号，只影响自己列表里的排序） */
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

/* 增补 v2 第 25.2 节：只写自己那条备注；留空保存＝删除自己那条 */
async function saveRemark() {
  if (remarkBusy.value) return
  remarkBusy.value = true
  try {
    await noticeApi.saveRemark(route.params.id, remarkDraft.value.trim())
    ElMessage.success(remarkDraft.value.trim() ? '备注已保存' : '已清空自己那条备注')
    await load()
  } catch (e) {
    ElMessage.error(friendly(e, '备注保存失败'))
  } finally {
    remarkBusy.value = false
  }
}

/* 增补 v2 第 25.5 节：设置提醒（YYYY-MM-DD HH:mm），到点由 ReminderWatcher 弹窗 */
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
  // 增补 v2 第 18.4 节：多节点通知「整条完成」前再多一道确认（nodeCount ≤ 1 保持原交互）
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

onMounted(load)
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

.body-text {
  background: #fafafa;
  border: 1px solid #ebeef5;
  border-radius: 6px;
  padding: 16px 18px;
  font-size: 19px;
  line-height: 1.85;
}

/* 备注：与正文同款排版，时间片段标红由 .t-red 负责 */
.note-text {
  background: #fafafa;
  border: 1px solid #ebeef5;
  border-radius: 6px;
  padding: 14px 18px;
  font-size: 19px;
  line-height: 1.85;
  color: #4e5969;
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

/* ——— 增补 v2 第 25 节新增区块（字号一律 ≥16px，与全站字号体系一致） ——— */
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

.remark-list {
  border: 1px solid #ebeef5;
  border-radius: 8px;
  background: #fafbfc;
  padding: 6px 16px;
  margin-bottom: 12px;
}

.remark-row {
  display: flex;
  align-items: baseline;
  gap: 4px;
  padding: 10px 2px;
  border-bottom: 1px dashed #ebeef5;
  font-size: 19px;
  line-height: 1.7;
  color: #1f2329;
}

.remark-row:last-child {
  border-bottom: none;
}

.remark-row.mine {
  background: #fffbe6;
}

.remark-org {
  font-weight: 700;
  color: #1f4e79;
  white-space: nowrap;
}

.remark-content {
  white-space: pre-wrap;
  word-break: break-word;
}

.remark-self {
  color: #b25b00;
  font-size: 16px;
}

.remark-empty {
  font-size: 17px;
  padding: 6px 2px 10px;
}

.remark-edit {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.remark-actions {
  display: flex;
  align-items: center;
  gap: 14px;
}
</style>
