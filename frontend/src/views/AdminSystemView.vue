<template>
  <AppLayout>
    <div class="page-wrap">
      <!-- 页标题 + Tab 胶囊导航：AI 配置已并入本页 -->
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

      <!-- Tab 3：数据导出 -->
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

      <!-- Tab 1：备份与清理 -->
      <div v-show="activeTab === 'backup'" class="tab-body">
      <!-- 1) 状态条：上次备份结果 / 执行频率与静默期 / mysqldump 探测 / 目录占用总计 -->
      <el-card shadow="never" class="backup-card">
        <div class="section-title">备份状态</div>
        <div class="status-bar">
          <div class="status-item">
            <div class="status-label">上次备份</div>
            <div class="status-value">
              <span class="num">{{ lastBackupTime }}</span>
              <span :class="lastBackupOk ? 'tag-done' : 'tag-overdue'">{{ lastBackupResult }}</span>
            </div>
            <div class="status-sub muted">{{ lastBackupNote }}</div>
          </div>
          <div class="status-item">
            <div class="status-label">执行频率</div>
            <div class="status-value">{{ intervalText }}</div>
            <div class="status-sub muted">{{ quietText }}</div>
          </div>
          <div class="status-item">
            <div class="status-label">mysqldump 探测</div>
            <div class="status-value">
              <span :class="dumpProbe.cls">{{ dumpProbe.text }}</span>
            </div>
            <div class="status-sub muted">{{ dumpProbe.hint }}</div>
          </div>
          <div class="status-item">
            <div class="status-label">备份目录占用</div>
            <div class="status-value num">{{ sizeText(totalBackupBytes) }}</div>
            <div class="status-sub muted">共 {{ months.length }} 个月份目录（含日份 / 月档 / 手动）</div>
          </div>
        </div>
      </el-card>

      <!-- 2) 操作区（三个动作各自 loading，互不阻塞）+ 3) 月份表 -->
      <el-card shadow="never" class="backup-card">
        <template #header>
          <div class="head">
            <span class="page-title">备份与清理</span>
            <div class="head-ops">
              <el-button type="primary" :loading="manualRunning" @click="runManual">手动备份</el-button>
              <el-button :loading="rollingRunning" @click="runRolling">刷新最新快照</el-button>
              <el-button type="success" :loading="yearlyRunning" @click="runYearly">年度快照</el-button>
            </div>
          </div>
        </template>

        <div class="section-title">备份月份（按 yyyy-MM 归档，点行展开该月文件明细）</div>

        <el-alert v-if="backupError" type="warning" show-icon :closable="false" class="backup-alert">
          <template #title>备份数据加载失败</template>
          <template #default>
            <div class="err-line">{{ backupError }}</div>
            <div class="err-line">
              请确认后端已实现 <code>/api/backups/months</code>；点右上角任一操作按钮可重试刷新。
            </div>
          </template>
        </el-alert>

        <el-table
          v-loading="monthsLoading"
          :data="months"
          border
          stripe
          row-key="period"
          :expand-row-keys="expandedPeriods"
          class="month-table"
          @expand-change="onExpandChange"
        >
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
              <div class="empty-text">暂无备份月份</div>
              <div class="empty-hint">点右上角「手动备份」可立即生成一份；每小时自动备份后也会出现在这里</div>
            </div>
          </template>

          <!-- 4) 展开：该月文件明细（只显示文件名，不显示长路径） -->
          <el-table-column type="expand">
            <template #default="{ row }">
              <div class="month-detail">
                <div v-if="detailLoading[row.period]" class="muted">明细加载中…</div>
                <el-table v-else :data="detailOf(row.period)" size="small" border>
                  <template #empty>
                    <div class="empty-state">
                      <div class="empty-text">该月没有备份记录</div>
                      <div class="empty-hint">目录里可能只剩未记账的历史文件</div>
                    </div>
                  </template>
                  <el-table-column label="文件名" min-width="260">
                    <template #default="{ row: file }">
                      <span class="mono">{{ fileName(file.filePath) }}</span>
                    </template>
                  </el-table-column>
                  <el-table-column label="类型" width="130">
                    <template #default="{ row: file }">
                      <span :class="typeOf(file.backupType).cls">{{ typeOf(file.backupType).text }}</span>
                    </template>
                  </el-table-column>
                  <el-table-column label="大小" width="120" align="right">
                    <template #default="{ row: file }">
                      <span class="num">{{ sizeText(file.sizeBytes) }}</span>
                    </template>
                  </el-table-column>
                  <el-table-column label="结果" width="110">
                    <template #default="{ row: file }">
                      <span :class="file.status === 'OK' ? 'tag-done' : 'tag-overdue'">{{ file.status || '—' }}</span>
                    </template>
                  </el-table-column>
                  <el-table-column label="时间" width="190">
                    <template #default="{ row: file }">
                      <span class="num">{{ formatDateTime(file.finishedAt || file.startedAt) }}</span>
                    </template>
                  </el-table-column>
                  <el-table-column label="说明" min-width="180">
                    <template #default="{ row: file }">
                      <span class="muted">{{ file.message || '—' }}</span>
                    </template>
                  </el-table-column>
                </el-table>
                <div class="detail-foot">
                  <el-button size="small" @click="loadMonthDetail(row.period, true)">刷新该月明细</el-button>
                </div>
              </div>
            </template>
          </el-table-column>

          <el-table-column label="月份" min-width="130">
            <template #default="{ row }"><span class="mono">{{ row.period }}</span></template>
          </el-table-column>
          <el-table-column label="日份" width="90" align="right">
            <template #default="{ row }"><span class="num">{{ row.dailyCount ?? 0 }}</span></template>
          </el-table-column>
          <el-table-column label="月档" width="90" align="center">
            <template #default="{ row }">
              <span :class="row.hasMonthly ? 'tag-done' : 'tag-run'">{{ row.hasMonthly ? '有' : '无' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="手动" width="90" align="right">
            <template #default="{ row }"><span class="num">{{ row.manualCount ?? 0 }}</span></template>
          </el-table-column>
          <el-table-column label="占用" width="120" align="right">
            <template #default="{ row }"><span class="num">{{ sizeText(row.totalBytes) }}</span></template>
          </el-table-column>
          <el-table-column label="留存" width="110" align="center">
            <template #default="{ row }">
              <el-switch
                :model-value="isRetained(row)"
                :loading="!!retainPending[row.period]"
                @change="(v) => toggleRetain(row, v)"
              />
            </template>
          </el-table-column>
          <el-table-column label="最后备份" width="190">
            <template #default="{ row }"><span class="num">{{ formatDateTime(row.lastBackupAt) }}</span></template>
          </el-table-column>
          <el-table-column label="操作" width="200" align="center">
            <template #default="{ row }">
              <el-tooltip :disabled="!isRetained(row)" content="该月已设为留存，请先取消留存" placement="top">
                <span class="del-wrap">
                  <el-button link type="danger" :disabled="isRetained(row)" @click="openDelete(row)">删除</el-button>
                </span>
              </el-tooltip>
              <span v-if="isRetained(row)" class="muted del-hint">先取消留存</span>
            </template>
          </el-table-column>
        </el-table>

        <div class="safety-hint">
          归档口径：<span class="mono">backups/rolling.sql.gz</span> 每小时覆盖（最新一份）；
          日份 <span class="mono">daily-&lt;日期&gt;.sql.gz</span> 与月档 <span class="mono">monthly-&lt;月份&gt;.sql.gz</span> 每月各一份；
          手动 <span class="mono">manual-&lt;时间戳&gt;.sql.gz</span> 永久留存。删除按整月执行，不动最新快照。
        </div>

        <!-- 5) 清理旧通知：与备份同属「备份与清理」，并入本卡片，不再单开一张 -->
        <div class="purge-strip" data-testid="purge-strip">
          <div class="purge-head">
            <span class="purge-title">清理旧通知</span>
            <el-tooltip placement="top" :show-after="120">
              <template #content>
                <div class="purge-tip">
                  <div>满足以下条件的通知会被永久删除，并级联删除时间节点与接收单位状态：</div>
                  <div>· 通知已整条完成（complete=1）；</div>
                  <div>· 且最晚时间节点的 node_time &lt; 所选日期 23:59:59（无节点的用 created_at）；</div>
                  <div>· 未完成的通知不会被删除，也不阻断本次清理；</div>
                  <div>· 删除前强制先做一份年度快照备份，备份失败则整体失败、一条都不删。</div>
                </div>
              </template>
              <span class="purge-help">删除口径 ⓘ</span>
            </el-tooltip>
          </div>
          <div class="purge-form">
            <span class="label">删除该日期之前的已完成通知：</span>
            <el-date-picker v-model="beforeDate" type="date" value-format="YYYY-MM-DD" placeholder="选择日期" :clearable="false" />
            <el-button type="danger" :disabled="!beforeDate" @click="openPurge">开始清理</el-button>
            <span class="muted purge-safety">删除前会自动做年度快照，失败不删。</span>
          </div>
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

      <!-- 二次确认：删除某个整月备份（写明将删文件数） -->
      <el-dialog v-model="deleteVisible" title="二次确认：删除该月备份" width="620px">
        <el-alert type="error" :closable="false" show-icon title="此操作不可恢复" />
        <div class="confirm-body">
          <p>
            将删除月份 <span class="mono">{{ deleteTarget && deleteTarget.period }}</span> 目录下的
            <b>{{ deleteFileCount }}</b> 个文件：
          </p>
          <ul>
            <li>日份 <b>{{ (deleteTarget && deleteTarget.dailyCount) || 0 }}</b> 份</li>
            <li>月档 <b>{{ deleteTarget && deleteTarget.hasMonthly ? 1 : 0 }}</b> 份</li>
            <li>手动备份 <b>{{ (deleteTarget && deleteTarget.manualCount) || 0 }}</b> 份</li>
          </ul>
          <p>同时删除这些文件对应的备份记录；<span class="mono">backups/rolling.sql.gz</span>（最新快照）不受影响。</p>
          <p class="danger-text">确认删除这一整个月？</p>
        </div>
        <template #footer>
          <el-button @click="deleteVisible = false">取消</el-button>
          <el-button type="danger" :loading="deleting" @click="doDelete">确认删除</el-button>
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

// ——— 备份：最近记录 / 月份汇总 / 明细 / 留存 / 删除 ———
const backups = ref([])
/** GET /api/backups/status 的返回值；未取到时为 null，状态条降级显示「未知」 */
const backupStatus = ref(null)
const months = ref([])
const monthsLoading = ref(false)
/** 备份数据统一错误提示（月份表上方 el-alert） */
const backupError = ref('')
const manualRunning = ref(false)
const rollingRunning = ref(false)
const yearlyRunning = ref(false)
/** period → 该月明细（GET /backups?period=） */
const monthDetails = ref({})
const detailLoading = ref({})
const expandedPeriods = ref([])
/** period → 留存切换中（各自独立，互不阻塞） */
const retainPending = ref({})
const deleteVisible = ref(false)
const deleteTarget = ref(null)
const deleting = ref(false)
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

/** 长路径 → 只留文件名 */
function fileName(path) {
  const s = String(path || '')
  const i = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'))
  return i >= 0 ? s.slice(i + 1) : s || '—'
}

/** 留存开关：后端用 0/1（缺记录视为 0），这里兼容布尔写法 */
function isRetained(row) {
  return row?.retain === 1 || row?.retain === true
}

/** 上次备份：后端按时间倒序，再兜一层排序，避免依赖返回顺序 */
const lastBackup = computed(() => {
  const list = backups.value
    .slice()
    .sort((a, b) => String(b.startedAt || '').localeCompare(String(a.startedAt || '')))
  return list[0] || null
})

const lastBackupTime = computed(() =>
  lastBackup.value ? formatDateTime(lastBackup.value.finishedAt || lastBackup.value.startedAt) : '暂无记录'
)

const lastBackupOk = computed(() => lastBackup.value?.status === 'OK')

const lastBackupResult = computed(() => {
  const r = lastBackup.value
  if (!r) return '未备份'
  return r.status === 'OK' ? '成功' : r.status || '失败'
})

const lastBackupNote = computed(() => {
  const r = lastBackup.value
  if (!r) return '还没有备份记录，点「刷新最新快照」可立即生成一份'
  return `${typeOf(r.backupType).text} · ${r.message || '无附加说明'}`
})

/**
 * 状态条的「mysqldump 探测 / 执行频率 / 夜间静默」三项一律读
 * GET /api/backups/status，不再写死间隔与静默时段，也不从备份记录反推。
 * 接口失败时 backupStatus 为 null，三项一律降级为「未知」，不牵连其它区块。
 */
const dumpProbe = computed(() => {
  const s = backupStatus.value
  if (!s) return { text: '未知', cls: 'tag-run', hint: '' }
  const message = s.detectMessage || ''
  if (s.mysqldumpAvailable === true) return { text: '可用', cls: 'tag-done', hint: message }
  if (s.mysqldumpAvailable === false) return { text: '未找到', cls: 'tag-overdue', hint: message }
  return { text: '未知', cls: 'tag-run', hint: message }
})

/** 单位换算常量（1 小时 = 60 分钟 × 60 秒），与后端下发的 intervalSeconds 无关 */
const SECONDS_PER_HOUR = 60 * 60
const SECONDS_PER_MINUTE = 60

/** intervalSeconds → 人类可读（整小时按小时；否则整分钟按分钟；其余按秒） */
const intervalText = computed(() => {
  const s = backupStatus.value
  const seconds = Number(s && s.intervalSeconds)
  if (!s || !Number.isFinite(seconds) || seconds <= 0) return '未知'
  if (seconds % SECONDS_PER_HOUR === 0) {
    const hours = seconds / SECONDS_PER_HOUR
    return `${hours === 1 ? '每小时' : `每 ${hours} 小时`}一次（${seconds} 秒）`
  }
  if (seconds % SECONDS_PER_MINUTE === 0) return `每 ${seconds / SECONDS_PER_MINUTE} 分钟一次（${seconds} 秒）`
  return `每 ${seconds} 秒一次`
})

/** quietStartHour / quietEndHour → 静默文案；inQuietPeriod 为 true 时追加「当前静默中」 */
const quietText = computed(() => {
  const s = backupStatus.value
  const start = Number(s && s.quietStartHour)
  const end = Number(s && s.quietEndHour)
  if (!s || !Number.isFinite(start) || !Number.isFinite(end)) return '未知'
  const hh = (h) => `${String(h).padStart(2, '0')}:00`
  const base = `夜间 ${hh(start)}–${hh(end)} 静默跳过，${hh(end)} 起自动恢复（不含 ${hh(end)}）`
  return s.inQuietPeriod === true ? `${base}（当前静默中）` : base
})

const totalBackupBytes = computed(() => months.value.reduce((sum, m) => sum + (Number(m.totalBytes) || 0), 0))

/** 删除确认里写明的文件数：日份 + 月档 + 手动 */
const deleteFileCount = computed(() => {
  const r = deleteTarget.value
  if (!r) return 0
  return (Number(r.dailyCount) || 0) + (r.hasMonthly ? 1 : 0) + (Number(r.manualCount) || 0)
})

function detailOf(period) {
  return monthDetails.value[period] || []
}

async function loadMonths() {
  monthsLoading.value = true
  try {
    const res = await backupApi.months()
    months.value = Array.isArray(res) ? res : res?.items || []
    backupError.value = ''
  } catch (e) {
    months.value = []
    backupError.value = e?.message || '加载备份月份失败'
  } finally {
    monthsLoading.value = false
  }
}

/** 最近记录：状态条取值用；失败不抛，交给月份表上方的统一错误提示 */
async function loadBackups() {
  try {
    const res = await backupApi.list()
    backups.value = Array.isArray(res) ? res : res?.items || []
  } catch (e) {
    backups.value = []
    if (!backupError.value) backupError.value = e?.message || '加载备份记录失败'
  }
}

/** 状态条配置：只读接口，失败一律降级（backupStatus=null → 「未知」），不占用备份区统一错误提示 */
async function loadBackupStatus() {
  try {
    const res = await backupApi.status()
    backupStatus.value = res && typeof res === 'object' ? res : null
  } catch (e) {
    backupStatus.value = null
  }
}

async function loadMonthDetail(period, force = false) {
  if (!period) return
  if (!force && monthDetails.value[period]) return
  detailLoading.value = { ...detailLoading.value, [period]: true }
  try {
    const res = await backupApi.list({ period })
    monthDetails.value = { ...monthDetails.value, [period]: Array.isArray(res) ? res : res?.items || [] }
  } catch (e) {
    monthDetails.value = { ...monthDetails.value, [period]: [] }
    ElMessage.error(`加载 ${period} 明细失败：${e?.message || '未知错误'}`)
  } finally {
    detailLoading.value = { ...detailLoading.value, [period]: false }
  }
}

function onExpandChange(row, expandedRows) {
  const periods = (expandedRows || []).map((r) => r.period)
  expandedPeriods.value = periods
  if (periods.includes(row.period)) loadMonthDetail(row.period)
}

/** 刷新汇总 + 状态条，并刷新当前已展开月份的明细 */
async function refreshBackups() {
  await Promise.all([loadMonths(), loadBackups()])
  const opened = expandedPeriods.value.filter((p) => months.value.some((m) => m.period === p))
  await Promise.all(opened.map((p) => loadMonthDetail(p, true)))
}

async function toggleRetain(row, value) {
  if (retainPending.value[row.period]) return
  retainPending.value = { ...retainPending.value, [row.period]: true }
  try {
    await backupApi.setRetain(row.period, value)
    row.retain = value ? 1 : 0
    ElMessage.success(value ? `${row.period} 已设为留存（不可删除）` : `${row.period} 已取消留存`)
    await refreshBackups()
  } catch (e) {
    // 不改 row.retain：开关的 :model-value 由数据推导，会自己弹回原状态
    ElMessage.error(e?.message || '设置留存失败')
  } finally {
    retainPending.value = { ...retainPending.value, [row.period]: false }
  }
}

function openDelete(row) {
  if (isRetained(row)) {
    ElMessage.warning('该月已设为留存，请先取消留存')
    return
  }
  deleteTarget.value = row
  deleteVisible.value = true
}

async function doDelete() {
  const row = deleteTarget.value
  if (!row) return
  deleting.value = true
  try {
    const res = await backupApi.removeMonth(row.period)
    const n = res && (res.deleted ?? res.files ?? res.count)
    deleteVisible.value = false
    ElMessage.success(n === undefined ? `${row.period} 已删除` : `${row.period} 已删除（${n} 个文件）`)
    const nextDetails = { ...monthDetails.value }
    delete nextDetails[row.period]
    monthDetails.value = nextDetails
    expandedPeriods.value = expandedPeriods.value.filter((p) => p !== row.period)
    deleteTarget.value = null
    await refreshBackups()
  } catch (e) {
    ElMessage.error(e?.message || '删除该月备份失败')
  } finally {
    deleting.value = false
  }
}

async function runManual() {
  manualRunning.value = true
  try {
    await backupApi.manual()
    ElMessage.success('手动备份已完成（manual-*.sql.gz）')
    await refreshBackups()
  } catch (e) {
    ElMessage.error(e?.message || '手动备份失败')
  } finally {
    manualRunning.value = false
  }
}

async function runRolling() {
  rollingRunning.value = true
  try {
    await backupApi.run()
    ElMessage.success('已刷新最新快照')
    await refreshBackups()
  } catch (e) {
    ElMessage.error(e?.message || '刷新最新快照失败')
  } finally {
    rollingRunning.value = false
  }
}

async function runYearly() {
  yearlyRunning.value = true
  try {
    await backupApi.yearly()
    ElMessage.success('已触发年度快照')
    await refreshBackups()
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
    await refreshBackups()
  } catch (e) {
    ElMessage.error(e?.message || '清理失败（若备份失败会拒绝删除）')
  } finally {
    purging.value = false
  }
}

onMounted(() => {
  loadTables()
  // 状态条三项另走 /backups/status，与备份列表并行拉取（互不阻塞，各自失败各自降级）
  loadBackupStatus()
  refreshBackups()
})
</script>

<style scoped>
/* ——— 页标题 + Tab 胶囊 ——— */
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

/* 清理旧通知：并入主卡片的危险操作条，不单开卡片 */
.purge-strip {
  margin-top: 16px;
  padding: 14px 16px;
  border: 1px solid #f3d6d3;
  border-left: 4px solid #d93026;
  border-radius: 8px;
  background: #fffbfb;
}

.purge-head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
}

.purge-title {
  font-size: 19px;
  font-weight: 700;
  color: #a3140a;
}

.purge-help {
  font-size: 16px;
  color: #b25a4a;
  border-bottom: 1px dashed #d9a79f;
  cursor: help;
}

.purge-tip {
  font-size: 15px;
  line-height: 1.8;
  max-width: 460px;
}

.purge-form {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.purge-form .label {
  font-size: 18px;
}

.purge-safety {
  font-size: 16px;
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

/* ——— 备份状态条 ——— */
.status-bar {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
  gap: 12px;
}

.status-item {
  background: #fafbfc;
  border: 1px solid #eef1f5;
  border-radius: 8px;
  padding: 12px 16px;
}

.status-label {
  font-size: 16px;
  color: #7a8290;
  margin-bottom: 6px;
}

.status-value {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 19px;
  font-weight: 700;
  line-height: 1.5;
  color: #1f2329;
}

.status-sub {
  margin-top: 6px;
  line-height: 1.6;
  word-break: break-word;
}

/* 月份表：展开区明细 */
.month-detail {
  padding: 8px 12px 4px 48px;
}

.detail-foot {
  margin-top: 10px;
  display: flex;
  justify-content: flex-end;
}

.backup-alert {
  margin-bottom: 12px;
}

.del-wrap {
  display: inline-flex;
}

.del-hint {
  margin-left: 6px;
}
</style>
