<template>
  <AppLayout>
    <div class="page-wrap">
      <el-card shadow="never" v-loading="pageLoading">
        <template #header>
          <div class="head">
            <span class="head-title">{{ isEdit ? '编辑通知' : '录入通知' }}</span>
            <el-button @click="back">返回列表</el-button>
          </div>
        </template>

        <el-form :model="form" label-width="104px" label-position="right">
          <el-form-item label="通知原文" required>
            <el-input
              v-model="form.content"
              type="textarea"
              :rows="12"
              resize="vertical"
              placeholder="把通知原文整段粘贴到这里（不限长度，支持多行、混写时间）"
              @paste="onPaste"
            />
            <div class="ai-row">
              <el-button type="primary" :loading="aiLoading" @click="runAiParse">AI 识别</el-button>
              <span class="hint">
                识别结果回填下面的标题/分类/时间节点，全部可手工改；AI 未启用或超时会自动回退本地规则（source=fallback），不会报错。
              </span>
            </div>
            <el-alert
              v-if="aiInfo"
              class="ai-alert"
              :type="aiInfo.type"
              :title="aiInfo.title"
              :closable="true"
              show-icon
              @close="aiInfo = null"
            />
            <el-collapse v-if="aiInfo && aiInfo.raw" class="raw-box">
              <el-collapse-item title="查看模型原始输出（便于排错）" name="raw">
                <pre class="pre-wrap raw">{{ aiInfo.raw }}</pre>
              </el-collapse-item>
            </el-collapse>
          </el-form-item>

          <el-form-item label="标题" required>
            <el-input v-model="form.title" maxlength="200" show-word-limit placeholder="简要标题（AI 会给 20 字以内，可修改）" />
          </el-form-item>

          <el-form-item label="分类" required>
            <el-radio-group v-model="form.category">
              <el-radio v-for="c in CATEGORIES" :key="c" :value="c">{{ c }}</el-radio>
            </el-radio-group>
          </el-form-item>

          <el-form-item label="通知日期" required>
            <div class="date-row">
              <el-date-picker
                v-model="form.noticeDate"
                type="date"
                value-format="YYYY-MM-DD"
                format="YYYY-MM-DD"
                placeholder="选择通知日期"
                :clearable="false"
                :disabled-date="isFutureDate"
                class="date-picker"
              />
              <span class="hint">默认今日；补录以前的通知请改这里</span>
            </div>
          </el-form-item>

          <el-form-item label="时间节点">
            <div class="nodes">
              <div v-for="(n, i) in form.nodes" :key="n.key" class="node-row">
                <div class="node-main">
                  <el-input
                    v-model="n.text"
                    placeholder="如 11.20 / 11.20 09:00 / 2026-11-20 / 本周五 / 今天 下午3点"
                    @input="syncNode(n)"
                  />
                  <div class="preview" :class="n.parsed.ok ? 'ok' : 'bad'">
                    <template v-if="n.parsed.ok">
                      → {{ n.parsed.display }}<span class="reason">（{{ n.parsed.reason }}）</span>
                    </template>
                    <template v-else>{{ n.parsed.message }}</template>
                  </div>
                </div>
                <el-input v-model="n.label" class="node-label" placeholder="节点说明，如 上报截止" maxlength="100" />
                <el-button link type="danger" @click="removeNode(i)">删除</el-button>
              </div>

              <div class="nodes-actions">
                <el-button plain @click="addNode">+ 添加时间节点</el-button>
                <span class="hint">可增删改；无时刻自动按当天 23:59 提交；节点完成状态在详情页勾选。</span>
              </div>
            </div>
          </el-form-item>

          <el-form-item label="备注">
            <el-input v-model="form.note" type="textarea" :rows="3" maxlength="2000" show-word-limit placeholder="备注（可空）" />
          </el-form-item>

          <!-- 增补 v2 第 25.7 节：部门/技术组录入的通知只有录入人自己能看到（scope=PRIVATE），
               接收单位固定为自己单位 —— 这里连「接收范围」这个表单项都不出现，避免误导成可选 -->
          <el-form-item v-if="isPrivateCreator">
            <div class="private-scope">
              <span class="scope-badge">接收单位：{{ auth.orgName || '本单位' }}</span>
              <span class="hint">部门/技术组录入的通知仅录入人自己可见（不发给其他单位，无需选择）</span>
            </div>
          </el-form-item>
          <el-form-item v-else label="接收范围" required>
            <div>
              <el-checkbox-group v-model="form.recipientOrgIds">
                <el-checkbox v-for="o in orgOptions" :key="o.id" :value="o.id">{{ o.name }}</el-checkbox>
              </el-checkbox-group>
              <div v-if="!orgOptions.length" class="hint">未取到单位列表（GET /api/orgs），可稍后重试</div>
            </div>
          </el-form-item>

          <el-form-item>
            <el-button type="primary" :loading="saving" @click="save">保存</el-button>
            <el-button @click="back">取消</el-button>
          </el-form-item>
        </el-form>
      </el-card>
    </div>
  </AppLayout>
</template>

<script setup>
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AppLayout from '../components/AppLayout.vue'
import { noticeApi, orgApi } from '../api/index.js'
import { useAuthStore } from '../stores/auth.js'
import { parseFriendlyDate } from '../utils/parseFriendlyDate.js'
import { formatDate, formatDateTime, todayLocalDate } from '../utils/time.js'
import { buildContactNote } from '../utils/aiNote.js'

const CATEGORIES = ['安全生产', '宣传文化', '物资保障', '其他']
// 粘贴后自动触发一次 AI 识别（dev 可关：VITE_AUTO_AI_PARSE_ON_PASTE=false）
const AUTO_AI_ON_PASTE = String(import.meta.env.VITE_AUTO_AI_PARSE_ON_PASTE ?? 'true') !== 'false'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

/** 部门/技术组账号：录入即私有（scope=PRIVATE，仅创建者可见），接收范围不选人 */
const isPrivateCreator = computed(() => auth.isPrivateScopeCreator)

const isEdit = computed(() => !!route.params.id)
const pageLoading = ref(false)
const saving = ref(false)
const aiLoading = ref(false)
const aiInfo = ref(null)
const orgOptions = ref([])

let nodeKey = 0
let autoParsed = false

const form = reactive({
  title: '',
  content: '',
  category: '安全生产',
  // 增补 v2 第 24.1 节：通知日期，默认今天；补录前期通知可改成过去的日期
  noticeDate: todayLocalDate(),
  note: '',
  nodes: [],
  recipientOrgIds: []
})

/** 通知日期不允许选未来（今天及以前都可选） */
function isFutureDate(d) {
  const today = todayLocalDate()
  const dstr = formatDate(d, '')
  return !!dstr && dstr > today
}

function newEmptyNode() {
  return { key: ++nodeKey, text: '', label: '', parsed: { ok: false, message: '待填写' }, originText: null, originNodeTime: null }
}

function addNode() {
  form.nodes.push(newEmptyNode())
}

function removeNode(index) {
  form.nodes.splice(index, 1)
}

function syncNode(node) {
  node.parsed = parseFriendlyDate(node.text)
}

/** 提交用 nodeTime：未改动的原节点沿用后端原值，避免 23:59:59 被压成 23:59:00 */
function nodePayloadTime(node) {
  if (node.originNodeTime && node.originText === node.text) return node.originNodeTime
  return node.parsed.ok ? node.parsed.dateTime : null
}

async function loadOrgs() {
  try {
    const res = await orgApi.list()
    const arr = Array.isArray(res) ? res : res?.items || []
    // 契约 §1：org 有 id/name/level（2=中心 3=部门）；level 缺失时按“全部”处理，避免误过滤
    const units = arr.filter((o) => o.level === undefined || o.level === null || Number(o.level) === 3)
    orgOptions.value = units.map((o) => ({ id: o.id, name: o.name }))
    if (!isEdit.value) {
      // 默认勾选「除技术组以外的全部单位」：技术组需操作者手动勾（增补 v2 第 14 节）。
      // 按名称含「技术组」识别，不硬编码 id —— 组织可增删改名，将来加第四个部门也会被默认勾上。
      const defaults = units.filter((o) => !String(o.name || '').includes('技术组'))
      // 容错：找不到含「技术组」的单位 → 退回默认全选；任何情况下都不许默认一个都不勾
      form.recipientOrgIds = (defaults.length ? defaults : units).map((o) => o.id)
    }
  } catch (e) {
    ElMessage.warning(`单位列表加载失败：${e?.message || '未知错误'}`)
  }
}

async function loadDetail() {
  if (!isEdit.value) return
  pageLoading.value = true
  try {
    const d = await noticeApi.detail(route.params.id)
    form.title = d.title || ''
    form.content = d.content || ''
    form.category = CATEGORIES.includes(d.category) ? d.category : '安全生产'
    // 编辑已有通知：回填原「通知日期」；老数据没有该字段时退回今天
    form.noticeDate = formatDate(d.noticeDate, '') || todayLocalDate()
    form.note = d.note || ''
    form.nodes = (d.nodes || []).map((n) => {
      const text = formatDateTime(n.nodeTime, '')
      const item = {
        key: ++nodeKey,
        text,
        label: n.label || '',
        parsed: parseFriendlyDate(text),
        originText: text,
        originNodeTime: n.nodeTime || null
      }
      return item
    })
    if (!form.nodes.length) addNode()
    form.recipientOrgIds = (d.units || []).map((u) => u.orgId).filter((x) => x !== null && x !== undefined)
  } catch (e) {
    ElMessage.error(e?.message || '加载通知失败')
  } finally {
    pageLoading.value = false
  }
}

/** 粘贴后延迟 450ms 再 AI 解析：必须记住句柄，卸载时清掉（增补 v2 第 32.1 节） */
let pasteTimer = null

function onPaste() {
  if (!AUTO_AI_ON_PASTE || isEdit.value || autoParsed) return
  if (pasteTimer) clearTimeout(pasteTimer)
  pasteTimer = setTimeout(() => {
    pasteTimer = null
    if (autoParsed || aiLoading.value) return
    if (form.content.trim().length < 10) return
    autoParsed = true
    runAiParse()
  }, 450)
}

onUnmounted(() => {
  if (pasteTimer) clearTimeout(pasteTimer)
  pasteTimer = null
})

async function runAiParse() {
  if (!form.content.trim()) {
    ElMessage.warning('请先粘贴通知原文')
    return
  }
  aiLoading.value = true
  try {
    const res = await noticeApi.aiParse(form.content, form.title, form.noticeDate)
    applyAiResult(res)
  } catch (e) {
    ElMessage.error(e?.message || 'AI 识别失败')
  } finally {
    aiLoading.value = false
  }
}

/**
 * 兼容两种 AI 返回结构：
 *   1) 契约形态   { date:'2026-11-20', time:'23:59', label:'…' }
 *   2) 后端实际形态 { nodeTime:'2026-11-20 23:59:00', label:'…' }
 * 曾经只认第 1 种，导致后端返回的 nodeTime 被整条丢弃 ——
 * 表现就是「AI 能填标题和分类，但时间节点是空的」。
 */
function normalizeAiNode(n) {
  if (!n || typeof n !== 'object') return null

  if (n.date) {
    const date = String(n.date).trim()
    if (!date) return null
    const t = String(n.time || '').trim()
    const time = /^\d{1,2}:\d{2}/.test(t) ? t.slice(0, 5) : '23:59'
    return { date, time }
  }

  const raw = String(n.nodeTime || n.node_time || n.time || '').trim()
  if (!raw) return null
  const m = raw.match(/^(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})(?:[ T](\d{1,2}:\d{2}))?/)
  if (!m) return null
  const date = `${m[1]}-${String(m[2]).padStart(2, '0')}-${String(m[3]).padStart(2, '0')}`
  const time = m[4] ? m[4].slice(0, 5) : '23:59'
  return { date, time }
}

function applyAiResult(res) {
  if (!res) return
  if (res.title) form.title = res.title
  if (res.category && CATEGORIES.includes(res.category)) form.category = res.category

  if (Array.isArray(res.nodes) && res.nodes.length) {
    const mapped = []
    res.nodes.forEach((n) => {
      const parts = normalizeAiNode(n)
      if (!parts) return
      const text = `${parts.date} ${parts.time}`
      mapped.push({
        key: ++nodeKey,
        text,
        label: n.label || '',
        parsed: parseFriendlyDate(text),
        originText: text,
        originNodeTime: `${text}:00`
      })
    })
    // 识别到节点就整体覆盖；一个都没识别出来时保留用户已手填的节点，不清空
    if (mapped.length) form.nodes = mapped
  }

  // 增补 v2 第 24.3 节：联系人 / 联系方式自动进备注（空备注直接写，已有内容换行追加，不覆盖）
  const contactResult = buildContactNote(form.note, res.contact, res.phone)
  if (contactResult.added) form.note = contactResult.note

  aiInfo.value = {
    type: res.source === 'ai' ? 'success' : 'warning',
    title:
      (res.source === 'ai'
        ? 'AI 识别完成（source=ai），请核对下面的标题/分类/时间节点'
        : 'AI 未启用或调用失败，已用本地规则兜底（source=fallback），请核对结果') +
      (contactResult.added ? `；联系人已自动写入备注：${contactResult.added}` : ''),
    raw: res.raw || ''
  }
}

function back() {
  router.push('/notices')
}

async function save() {
  if (saving.value) return
  if (!form.content.trim()) {
    ElMessage.warning('请填写通知原文')
    return
  }
  if (!form.title.trim()) {
    ElMessage.warning('请填写标题')
    return
  }
  if (!isPrivateCreator.value && !form.recipientOrgIds.length) {
    ElMessage.warning('请至少选择一个接收单位')
    return
  }
  if (!form.noticeDate) {
    ElMessage.warning('请选择通知日期')
    return
  }

  const nodes = []
  for (let i = 0; i < form.nodes.length; i += 1) {
    const n = form.nodes[i]
    if (!n.text.trim()) continue
    const nodeTime = nodePayloadTime(n)
    if (!nodeTime) {
      ElMessage.error(`第 ${i + 1} 个时间节点无法解析：${n.text}`)
      return
    }
    nodes.push({ nodeTime, label: n.label || '' })
  }

  const payload = {
    title: form.title.trim(),
    content: form.content,
    category: form.category,
    // 增补 v2 第 24.1 节：随 POST/PUT /api/notices 一起提交
    noticeDate: form.noticeDate || todayLocalDate(),
    note: form.note,
    nodes,
    // 部门/技术组：接收单位固定为自己（后端同样强制），并显式声明 scope=PRIVATE（增补 v2 第 25.7 节）
    recipientOrgIds: isPrivateCreator.value
      ? [auth.orgId].filter((x) => x !== null && x !== undefined)
      : form.recipientOrgIds.slice()
  }
  if (isPrivateCreator.value) payload.scope = 'PRIVATE'

  saving.value = true
  try {
    let createdId = null
    if (isEdit.value) {
      await noticeApi.update(route.params.id, payload)
      createdId = Number(route.params.id)
      ElMessage.success('已保存')
    } else {
      const res = await noticeApi.create(payload)
      createdId =
        (res && (res.id || (res.notice && res.notice.id))) ||
        (typeof res === 'number' ? res : null)
      ElMessage.success('已保存')
    }
    if (createdId) router.push({ path: '/notices', query: { focus: String(createdId) } })
    else router.push('/notices')
  } catch (e) {
    ElMessage.error(e?.message || '保存失败')
  } finally {
    saving.value = false
  }
}

onMounted(async () => {
  await loadOrgs()
  await loadDetail()
  if (!form.nodes.length) addNode()
})

// 同一组件内切换 :id（编辑另一条）时重新载入
watch(
  () => route.params.id,
  async (v) => {
    if (!v) {
      // 编辑某条 → 再点「录入通知」时不换组件实例，表单会残留上一条的内容。
      // 通知日期必须回到「今天」默认值，否则会把另一条通知的日期当成新通知的通知日期提交。
      form.noticeDate = todayLocalDate()
      return
    }
    await loadDetail()
    if (!form.nodes.length) addNode()
  }
)
</script>

<style scoped>
.private-scope {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.scope-badge {
  font-size: 19px;
  font-weight: 700;
  color: #1f4e79;
  background: #eef4ff;
  border: 1px solid #c9dcf6;
  border-radius: 999px;
  padding: 2px 16px;
}

.head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.head-title {
  font-size: 26px;
  font-weight: 700;
  line-height: 1.4;
}

.ai-row {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 10px;
}

.ai-alert {
  margin-top: 10px;
}

/* 通知日期（增补 v2 第 24.1 节）：控件 + 灰字提示同一行 */
.date-row {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
}

.date-picker {
  width: 220px;
}

.raw-box {
  margin-top: 8px;
}

.raw {
  margin: 0;
  font-size: 16px;
  color: #4e5969;
  max-height: 220px;
  overflow: auto;
}

.nodes {
  width: 100%;
}

.node-row {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  margin-bottom: 12px;
}

.node-main {
  width: 340px;
}

.node-label {
  width: 240px;
}

.preview {
  margin-top: 4px;
  font-size: 16px;
  line-height: 1.7;
}

.preview.ok {
  color: #1a7f37;
}

.preview.bad {
  color: #d93026;
}

.preview .reason {
  color: #909399;
}

.nodes-actions {
  display: flex;
  align-items: center;
  gap: 12px;
}
</style>
