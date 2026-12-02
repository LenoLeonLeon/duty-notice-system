<template>
  <AppLayout>
    <div class="page-wrap">
      <!-- 页标题 + Tab 胶囊导航：AI 配置已并入本页（增补 v2 第 17.1 节） -->
      <el-card shadow="never" class="tabs-card">
        <div class="tabs-head">
          <span class="page-title">系统维护</span>
          <el-tabs v-model="activeTab" class="sys-tabs">
            <el-tab-pane label="备份与清理" name="backup" />
            <el-tab-pane label="AI 配置" name="ai" />
            <el-tab-pane label="数据导出" name="export" />
          </el-tabs>
        </div>
      </el-card>

      <!-- Tab 3：数据导出（崩溃后手，增补 v2 第 10.1 节） -->
      <div v-show="activeTab === 'export'" class="tab-body">
      <el-card shadow="never" class="export-card">
        <template #header>
          <div class="head">
            <span class="page-title">数据导出</span>
            <div class="head-ops">
              <el-button :loading="tablesLoading" @click="loadTables">刷新表清单</el-button>
              <el-button
                type="primary"
                :loading="zipping"
                @click="downloadAll"
                >全部下载 ZIP</el-button
              >
            </div>
          </div>
        </template>

        <div class="export-lead">
          把数据库里的表导出成 CSV（每行一条记录，Excel 可直接打开）。主界面或数据库异常时，用它先把数据保存下来。
          若电脑装了 IDM / 迅雷 等下载管理器，它会接管 .zip / .csv，系统会自动改用浏览器下载方式保存（文件在下载列表里）。
        </div>

        <el-alert v-if="exportError" type="warning" show-icon :closable="false" class="export-alert">
          <template #title>数据导出功能暂时不可用</template>
          <template #default>
            <div class="err-line">{{ exportError }}</div>
            <div class="err-line">
              主界面异常时可改用兜底页下载：
              <a :href="safetyUrl" target="_blank" rel="noopener">{{ safetyUrl }}</a>
            </div>
            <div class="err-line">（如刚部署完，请确认后端已实现 <code>/api/export/*</code> 三个接口）</div>
          </template>
        </el-alert>

        <el-table
          v-else
          v-loading="tablesLoading"
          :data="tables"
          border
          stripe
          class="export-table"
        >
          <template #empty>
            <div class="empty-state">
              <svg class="empty-icon" viewBox="0 0 64 64" fill="none" aria-hidden="true">
                <rect x="10" y="12" width="44" height="40" rx="5" stroke="currentColor" stroke-width="2.6" />
                <path d="M10 24h44M26 24v28M10 36h44" stroke="currentColor" stroke-width="2.6" />
              </svg>
              <div class="empty-text">暂无可导出的表</div>
              <div class="empty-hint">点右上角「刷新表清单」重试，或改用兜底页 {{ safetyUrl }}</div>
            </div>
          </template>

          <el-table-column label="表名" min-width="180">
            <template #default="{ row }"><span class="mono">{{ row.name }}</span></template>
          </el-table-column>
          <el-table-column label="说明" min-width="160">
            <template #default="{ row }">{{ row.label || '—' }}</template>
          </el-table-column>
          <el-table-column label="行数" width="140" align="right">
            <template #default="{ row }">
              <span class="num">{{ rowCount(row.rows) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="180" align="center">
            <template #default="{ row }">
              <el-button type="primary" link :loading="downloading === row.name" @click="downloadOne(row)"
                >下载 CSV</el-button
              >
            </template>
          </el-table-column>
        </el-table>

        <div class="safety-hint">
          兜底提示：主界面异常时，可直接用浏览器打开
          <a :href="safetyUrl" target="_blank" rel="noopener">{{ safetyUrl }}</a>
          （后端自带的静态导出页，零依赖、不经前端）。
        </div>
      </el-card>
      </div>

      <!-- Tab 1：备份与清理（备份列表 / 立即备份 / 年度快照 / 清理旧通知） -->
      <div v-show="activeTab === 'backup'" class="tab-body">
      <el-card shadow="never" v-loading="loading" class="backup-card">
        <template #header>
          <div class="head">
            <span class="page-title">备份与清理</span>
            <div class="head-ops">
              <el-button @click="loadBackups">刷新</el-button>
              <el-button type="primary" :loading="running" @click="runRolling">立即备份（滚动）</el-button>
              <el-button type="success" :loading="yearlyRunning" @click="runYearly">立即存年度快照</el-button>
            </div>
          </div>
        </template>

        <div class="section-title">最近备份记录（最多 30 条）</div>
        <el-table :data="backups" border stripe>
          <template #empty>
            <div class="empty-state">
              <svg class="empty-icon" viewBox="0 0 64 64" fill="none" aria-hidden="true">
                <ellipse cx="32" cy="18" rx="18" ry="7" stroke="currentColor" stroke-width="2.6" />
                <path
                  d="M14 18v28c0 3.9 8.1 7 18 7s18-3.1 18-7V18"
                  stroke="currentColor"
                  stroke-width="2.6"
                />
                <path d="M14 32c0 3.9 8.1 7 18 7s18-3.1 18-7" stroke="currentColor" stroke-width="2.6" />
              </svg>
              <div class="empty-text">暂无备份记录</div>
              <div class="empty-hint">点右上角「立即备份（滚动）」可手工触发一次</div>
            </div>
          </template>
          <el-table-column label="ID" prop="id" width="80" align="center" />
          <el-table-column label="类型" width="130">
            <template #default="{ row }">
              <span :class="typeOf(row.backupType).cls">{{ typeOf(row.backupType).text }}</span>
            </template>
          </el-table-column>
          <el-table-column label="文件" min-width="240">
            <template #default="{ row }"><span class="mono">{{ row.filePath || '—' }}</span></template>
          </el-table-column>
          <el-table-column label="大小" width="120" align="right">
            <template #default="{ row }"><span class="num">{{ sizeText(row.sizeBytes) }}</span></template>
          </el-table-column>
          <el-table-column label="开始时间" width="170">
            <template #default="{ row }"><span class="num">{{ formatDateTime(row.startedAt) }}</span></template>
          </el-table-column>
          <el-table-column label="结束时间" width="170">
            <template #default="{ row }"><span class="num">{{ formatDateTime(row.finishedAt) }}</span></template>
          </el-table-column>
          <el-table-column label="结果" width="110">
            <template #default="{ row }">
              <span :class="row.status === 'OK' ? 'tag-done' : 'tag-overdue'">{{ row.status }}</span>
            </template>
          </el-table-column>
          <el-table-column label="说明" min-width="180">
            <template #default="{ row }"><span class="muted">{{ row.message || '—' }}</span></template>
          </el-table-column>
        </el-table>
      </el-card>

      <el-card shadow="never" class="purge-card">
        <div class="section-title">清理旧通知</div>
        <div class="criteria">
          <div>删除口径（契约 13.1）：满足以下条件的通知会被<b>永久删除</b>，并级联删除其时间节点与接收单位状态。</div>
          <ul>
            <li>通知已<b>整条完成</b>（complete=1）；</li>
            <li>且<b>最晚时间节点</b>的 node_time &lt; 所选日期 23:59:59（无节点的通知用 created_at 判断）；</li>
            <li>未完成的通知<b>不会</b>被删除（不在候选集，也不阻断本次清理）；</li>
            <li>删除前系统会<b>强制先做一份年度快照备份</b>，备份失败则整体失败、一条都不删。</li>
          </ul>
        </div>
        <div class="purge-form">
          <span class="label">删除该日期之前的已完成通知：</span>
          <el-date-picker v-model="beforeDate" type="date" value-format="YYYY-MM-DD" placeholder="选择日期" :clearable="false" />
          <el-button type="danger" :disabled="!beforeDate" @click="openPurge">开始清理</el-button>
        </div>
      </el-card>

      </div>

      <!-- Tab 2：AI 配置（原 /admin/ai 全部功能，表单逻辑在 components/AiConfigPanel.vue） -->
      <AiConfigPanel v-if="activeTab === 'ai'" />

      <el-dialog v-model="purgeVisible" title="二次确认：清理旧通知" width="640px">
        <el-alert type="error" :closable="false" show-icon title="此操作不可恢复" />
        <div class="confirm-body">
          <p>将要删除：<b>整条已完成</b>，且<b>最晚时间节点早于 {{ beforeDate }} 23:59:59</b> 的全部通知。</p>
          <p>无时间节点的通知按<b>录入时间</b>（created_at）判断；未完成的通知不会删除。</p>
          <p>删除前会自动生成年度快照备份到 <span class="mono">backups/yearly/yyyy.sql.gz</span>，备份失败则本次删除会被拒绝。</p>
          <p class="danger-text">确认按上述口径执行清理？</p>
        </div>
        <template #footer>
          <el-button @click="purgeVisible = false">取消</el-button>
          <el-button type="danger" :loading="purging" @click="doPurge">确认删除</el-button>
        </template>
      </el-dialog>
    </div>
  </AppLayout>
</template>

<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import AppLayout from '../components/AppLayout.vue'
import AiConfigPanel from '../components/AiConfigPanel.vue'
import { backupApi, exportApi, noticeApi } from '../api/index.js'
import { formatDateTime } from '../utils/time.js'

const backups = ref([])
const loading = ref(false)
const running = ref(false)
const yearlyRunning = ref(false)
const purging = ref(false)

const beforeDate = ref('')
const purgeVisible = ref(false)

/**
 * Tab 状态：backup（备份与清理）/ ai（AI 配置）/ export（数据导出）。
 * 契约 17.1 要求旧链接 /admin/ai 重定向到本页的 AI 分区，因此支持 ?tab=ai 直达。
 */
const route = useRoute()
const TAB_KEYS = ['backup', 'ai', 'export']
const initialTab = String(route.query.tab || '')
const activeTab = ref(TAB_KEYS.includes(initialTab) ? initialTab : 'backup')
watch(
  () => route.query.tab,
  (v) => {
    const t = String(v || '')
    if (TAB_KEYS.includes(t)) activeTab.value = t
  }
)

// ——— 数据导出状态 ———
const tables = ref([])
const tablesLoading = ref(false)
const zipping = ref(false)
const downloading = ref(null)
/** 接口不可用时的友好提示（不白屏、不抛未捕获异常） */
const exportError = ref('')

/** 兜底页地址：http://<服务器>:8080/safety.html（前端可能不在 8080 端口，故显式写 8080） */
const safetyUrl = computed(() => {
  const host = (typeof window !== 'undefined' && window.location.hostname) || '127.0.0.1'
  return `${window.location.protocol}//${host}:8080/safety.html`
})

function typeOf(t) {
  return (
    {
      ROLLING: { text: '滚动备份', cls: 'tag-run' },
      YEARLY: { text: '年度快照', cls: 'tag-long' },
      MANUAL: { text: '手动备份', cls: 'tag-short' }
    }[t] || { text: t || '—', cls: 'tag-run' }
  )
}

function sizeText(bytes) {
  const n = Number(bytes)
  if (!Number.isFinite(n) || n <= 0) return '—'
  if (n < 1024) return `${n} B`
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`
  return `${(n / 1024 / 1024).toFixed(2)} MB`
}

function rowCount(v) {
  const n = Number(v)
  return Number.isFinite(n) ? n.toLocaleString('zh-CN') : '—'
}

function describeExportError(e) {
  // 本文件自己组装的友好错误（票据兜底失败等），直接用它的话术
  if (e?.friendly) return e.message
  const raw = e?.message || '未知错误'
  if (e?.status === 404 || e?.code === 404) return `服务端未提供该导出接口（404）：${raw}`
  if (e?.status === 403 || e?.code === 403) return `当前账号无导出权限（仅管理员可用）：${raw}`
  if (e?.status === 204) return `服务端返回 204（无内容），没有拿到文件：${raw}`
  if (e?.status >= 500) return `服务端内部错误（HTTP ${e.status}）：${raw}`
  if (!e?.status && !e?.code) return `网络或服务不可达：${raw}`
  return raw
}

async function loadTables() {
  tablesLoading.value = true
  exportError.value = ''
  try {
    const res = await exportApi.tables()
    const list = Array.isArray(res) ? res : res?.items || []
    tables.value = list
    if (!list.length) exportError.value = '服务端返回了空的表清单，导出功能可能尚未启用。'
  } catch (e) {
    tables.value = []
    exportError.value = describeExportError(e)
  } finally {
    tablesLoading.value = false
  }
}

function filenameFrom(disposition, fallback) {
  if (!disposition) return fallback
  const star = /filename\*=UTF-8''([^;]+)/i.exec(disposition)
  if (star && star[1]) {
    try {
      return decodeURIComponent(star[1].trim())
    } catch (e) {
      /* 落到下面的普通 filename */
    }
  }
  const plain = /filename="?([^";]+)"?/i.exec(disposition)
  if (plain && plain[1]) return plain[1].trim()
  return fallback
}

function stamp() {
  const d = new Date()
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}${p(d.getMonth() + 1)}${p(d.getDate())}-${p(d.getHours())}${p(d.getMinutes())}${p(
    d.getSeconds()
  )}`
}

/** 触发浏览器下载（blob → createObjectURL → 隐藏 a 点击 → 释放） */
function saveBlob(blob, filename) {
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  a.rel = 'noopener'
  a.style.display = 'none'
  document.body.appendChild(a)
  a.click()
  document.body.removeChild(a)
  setTimeout(() => URL.revokeObjectURL(url), 3000)
}

/**
 * 校验拿到的确实是文件。
 * 后端业务错误是 HTTP 200 + {code!=0}（增补 13.4），走 blob 时会变成一个 JSON Blob，
 * 必须当场识别并转成可读错误，绝不能让用户下载到一份错误 JSON。
 */
async function assertRealFile(res, fallbackName) {
  const status = res?.status
  const blob = res?.data
  // 204 / 非 200：服务端没给文件（实测后端 all.zip 对浏览器返回 204 空响应）
  if (status === 204) {
    throw Object.assign(new Error('响应体为空，服务端未返回 ZIP 内容'), { status: 204 })
  }
  if (status && status !== 200) {
    throw Object.assign(new Error(`HTTP ${status}`), { status })
  }
  if (!blob || typeof blob.size !== 'number') {
    throw new Error('服务端未返回文件内容')
  }
  const type = String(blob.type || '')
  if (/json/i.test(type)) {
    const text = await blob.text()
    let body = null
    try {
      body = JSON.parse(text)
    } catch (e) {
      body = null
    }
    if (body && body.code !== undefined && body.code !== 0) {
      const err = new Error(body.message || '导出失败')
      err.code = body.code
      throw err
    }
    throw new Error('服务端返回了 JSON 而不是文件，导出功能可能未启用')
  }
  if (/html/i.test(type)) {
    throw new Error('服务端返回了 HTML 页面而不是文件（接口可能不存在或未授权）')
  }
  if (!blob.size) {
    throw new Error('导出文件为空，请稍后重试')
  }
  const headers = res?.headers || {}
  const disposition = headers['content-disposition'] || headers['Content-Disposition'] || ''
  return { blob, filename: filenameFrom(disposition, fallbackName) }
}

/**
 * 判断这次 blob 请求是不是"根本没拿到文件"。
 * IDM 下载管理器的 Advanced Integration 会拦截 .zip/.csv 的 XHR，
 * 伪造 204 + 空响应体把内容吞掉（实测 statusText 为
 * "Intercepted by the IDM Advanced Integration"），此时必须换原生下载。
 */
function isNoFile(res) {
  if (!res) return true
  if (res.status === 204) return true
  const blob = res?.data
  if (!blob || typeof blob.size !== 'number') return true
  return blob.size === 0
}

/**
 * 浏览器原生下载（IDM/迅雷 会接管存盘）。
 * 原生下载带不了 Authorization 头，所以先换一张一次性票据：
 * POST /api/export/ticket → ?ticket=<ticket>（一次性、120 秒过期、绑定 userId）。
 * 用 <a download> 点击而不是改 location.href：后者是顶层导航，
 * 万一响应被拦成 204 会把整个 SPA 文档顶掉（实测会退回首页）；
 * 锚点点击不换文档，只在不行时静默失败。
 */
async function nativeDownload(path, query) {
  let ticket
  try {
    const data = await exportApi.ticket()
    ticket = data?.ticket
  } catch (e) {
    const err = new Error(`改用浏览器下载失败（取下载票据出错）：${describeExportError(e)}`)
    err.friendly = true
    throw err
  }
  if (!ticket) {
    const err = new Error(
      '改用浏览器下载失败：服务端没有返回下载票据，导出接口可能尚未部署（需要 POST /api/export/ticket）'
    )
    err.friendly = true
    throw err
  }
  const qs = new URLSearchParams({ ...(query || {}), ticket }).toString()
  const url = `/api${path}?${qs}`
  const a = document.createElement('a')
  a.href = url
  a.download = ''
  a.rel = 'noopener'
  a.style.display = 'none'
  document.body.appendChild(a)
  a.click()
  document.body.removeChild(a)
  ElMessage.success('已改用浏览器下载（装 IDM/迅雷 会接管保存，请在下载列表里查看）')
  return url
}

/**
 * 下载一个导出文件：先用 axios blob（带 Bearer）拿；
 * 被下载管理器吞掉（204 / 空响应体）时，自动改用票据 + 浏览器原生下载。
 */
async function downloadExport(apiCall, path, query, fallbackName) {
  let res = null
  try {
    res = await apiCall()
  } catch (e) {
    // 只有"没内容"才值得兜底；404/403/500 等真错误交给上层做友好提示
    if (e?.status !== 204) throw e
  }
  if (!isNoFile(res)) {
    const { blob, filename } = await assertRealFile(res, fallbackName)
    saveBlob(blob, filename)
    ElMessage.success(`已开始下载 ${filename}`)
    return
  }
  await nativeDownload(path, query)
}

async function downloadOne(row) {
  if (downloading.value) return
  downloading.value = row.name
  const label = row.label || row.name
  try {
    await downloadExport(
      () => exportApi.table(row.name),
      '/export/table',
      { name: row.name },
      `${label}-${stamp()}.csv`
    )
  } catch (e) {
    ElMessage.error(`下载「${label}」失败：${describeExportError(e)}`)
  } finally {
    downloading.value = null
  }
}

async function downloadAll() {
  if (zipping.value) return
  zipping.value = true
  try {
    await downloadExport(
      () => exportApi.allZip(),
      '/export/all.zip',
      null,
      `数据导出-${stamp()}.zip`
    )
  } catch (e) {
    ElMessage.error(`全部下载失败：${describeExportError(e)}`)
  } finally {
    zipping.value = false
  }
}

async function loadBackups() {
  loading.value = true
  try {
    const res = await backupApi.list()
    backups.value = Array.isArray(res) ? res : res?.items || []
  } catch (e) {
    ElMessage.error(e?.message || '加载备份记录失败')
  } finally {
    loading.value = false
  }
}

async function runRolling() {
  running.value = true
  try {
    await backupApi.run()
    ElMessage.success('已触发滚动备份')
    await loadBackups()
  } catch (e) {
    ElMessage.error(e?.message || '备份失败')
  } finally {
    running.value = false
  }
}

async function runYearly() {
  yearlyRunning.value = true
  try {
    await backupApi.yearly()
    ElMessage.success('已触发年度快照')
    await loadBackups()
  } catch (e) {
    ElMessage.error(e?.message || '年度快照失败')
  } finally {
    yearlyRunning.value = false
  }
}

function openPurge() {
  if (!beforeDate.value) {
    ElMessage.warning('请选择日期')
    return
  }
  purgeVisible.value = true
}

async function doPurge() {
  purging.value = true
  try {
    const res = await noticeApi.purge(beforeDate.value)
    purgeVisible.value = false
    const deleted = res && (res.deleted ?? res.count ?? res.deletedCount)
    ElMessage.success(deleted === undefined ? '清理已执行' : `清理完成，删除 ${deleted} 条`)
    await loadBackups()
  } catch (e) {
    ElMessage.error(e?.message || '清理失败（若备份失败会拒绝删除）')
  } finally {
    purging.value = false
  }
}

onMounted(() => {
  loadTables()
  loadBackups()
})
</script>

<style scoped>
/* ——— 页标题 + Tab 胶囊（契约 11.2：选中为主色实底白字，未选中灰底） ——— */
.tabs-card {
  margin-bottom: 16px;
}

.tabs-head {
  display: flex;
  align-items: center;
  gap: 24px;
  flex-wrap: wrap;
}

.sys-tabs {
  flex: 1;
  min-width: 0;
}

.sys-tabs :deep(.el-tabs__header) {
  margin: 0;
}

.sys-tabs :deep(.el-tabs__nav-wrap::after) {
  display: none;
}

.sys-tabs :deep(.el-tabs__active-bar) {
  display: none;
}

.sys-tabs :deep(.el-tabs__item) {
  height: auto;
  /* !important：Element Plus 对首/末项强制 padding-left/right:0，会把胶囊内边距吃掉，
     导致首个胶囊的文字贴边（看起来像被裁掉一个字）。这里统一成对称内边距。 */
  padding: 7px 22px !important;
  margin-right: 10px;
  border-radius: 999px;
  background: #eef1f5;
  color: #4e5969;
  font-size: 19px;
  font-weight: 600;
  line-height: 1.5;
}

.sys-tabs :deep(.el-tabs__item.is-active) {
  background: var(--brand);
  color: #fff;
}

.sys-tabs :deep(.el-tabs__item:hover) {
  color: var(--brand);
}

.sys-tabs :deep(.el-tabs__item.is-active:hover) {
  color: #fff;
}

.head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.head-ops {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
}

.section-title {
  font-size: 19px;
  font-weight: 700;
  margin-bottom: 12px;
}

.mono {
  font-family: Consolas, 'Courier New', monospace;
  font-size: 16px;
}

.export-card {
  margin-bottom: 16px;
}

.export-lead {
  font-size: 16px;
  line-height: 1.75;
  color: #5b6472;
  margin-bottom: 14px;
}

.export-alert {
  margin-bottom: 4px;
}

.err-line {
  font-size: 16px;
  line-height: 1.8;
  word-break: break-all;
}

.export-alert code {
  background: #fff;
  border: 1px solid #f0d9b5;
  border-radius: 4px;
  padding: 0 5px;
  font-family: Consolas, 'Courier New', monospace;
}

.safety-hint {
  margin-top: 14px;
  padding: 10px 14px;
  font-size: 16px;
  line-height: 1.8;
  color: #4a6b8a;
  background: #eaf1f8;
  border: 1px solid #d3e2f0;
  border-radius: 8px;
  word-break: break-all;
}

.safety-hint a,
.err-line a {
  color: #1f4e79;
  font-weight: 700;
}

.backup-card {
  margin-bottom: 16px;
}

.purge-card {
  margin-top: 0;
}

.criteria {
  font-size: 16px;
  line-height: 1.8;
  color: #4e5969;
  background: #fafbfc;
  border: 1px solid #eef1f5;
  border-radius: 8px;
  padding: 14px 18px;
}

.criteria ul {
  margin: 8px 0 0;
  padding-left: 24px;
}

.purge-form {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 16px;
  flex-wrap: wrap;
}

.purge-form .label {
  font-size: 19px;
}

.confirm-body {
  margin-top: 14px;
  font-size: 19px;
  line-height: 1.8;
  color: #4e5969;
}

.confirm-body p {
  margin: 8px 0;
}

.danger-text {
  color: #d93026;
  font-weight: 700;
}
</style>
