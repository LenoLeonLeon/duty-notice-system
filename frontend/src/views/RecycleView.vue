<template>
  <AppLayout>
    <div class="page-wrap">
      <el-card shadow="never" class="card">
        <template #header>
          <div class="head">
            <div class="head-left">
              <el-button @click="goList">← 返回通知列表</el-button>
              <span class="head-title">回收站</span>
            </div>
            <div class="head-ops">
              <el-button :loading="loading" @click="load">刷新</el-button>
            </div>
          </div>
        </template>

        <!-- 保留期规则：进页面第一眼就能看到（增补 v2 第 18.3 节） -->
        <el-alert
          class="retain-tip"
          type="info"
          :closable="false"
          show-icon
          title="回收站内的通知保留 3 天，逾期自动清除"
        />

        <!-- 接口未就绪 / 无权限：给中文提示，绝不白屏 -->
        <el-alert
          v-if="loadError"
          class="err-tip"
          type="warning"
          :closable="false"
          show-icon
          :title="loadError"
        >
          <span>{{ loadErrorHint }}</span>
          <el-button link type="primary" @click="load">重新加载</el-button>
        </el-alert>

        <el-table v-loading="loading" :data="rows" border stripe row-key="id" class="recycle-table">
          <template #empty>
            <div class="empty-state">
              <svg class="empty-icon" viewBox="0 0 64 64" fill="none" aria-hidden="true">
                <path d="M14 20h36" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" />
                <path d="M22 20v-4h20v4" stroke="currentColor" stroke-width="2.6" stroke-linejoin="round" />
                <path
                  d="M18 20l2.4 28h23.2L46 20"
                  stroke="currentColor"
                  stroke-width="2.6"
                  stroke-linejoin="round"
                />
                <path d="M28 29v11M36 29v11" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" />
              </svg>
              <div class="empty-text">回收站是空的</div>
              <div class="empty-hint">被删除的通知会在这里保留 3 天，期间可以恢复；超过 3 天系统自动清理。</div>
            </div>
          </template>

          <el-table-column label="标题" min-width="320">
            <template #default="{ row }">
              <div class="title-line">{{ row.title }}</div>
            </template>
          </el-table-column>

          <el-table-column label="分类" width="150">
            <template #default="{ row }">
              <span class="tag-run">{{ row.category || '未分类' }}</span>
            </template>
          </el-table-column>

          <el-table-column label="节点数" width="110" align="center">
            <template #default="{ row }">
              <span class="num">{{ row.nodeCount ?? 0 }}</span>
            </template>
          </el-table-column>

          <el-table-column label="删除时间" width="230">
            <template #default="{ row }">
              <div class="num">{{ formatDateTime(row.deletedAt) }}</div>
              <div class="left-days">{{ leftDaysText(row.deletedAt) }}</div>
            </template>
          </el-table-column>

          <el-table-column label="删除人" width="150">
            <template #default="{ row }">{{ row.deletedByName || '—' }}</template>
          </el-table-column>

          <el-table-column label="操作" width="250" fixed="right">
            <template #default="{ row }">
              <div class="ops">
                <el-button class="op-btn" type="primary" plain :loading="busyId === row.id" @click="doRestore(row)">
                  恢复
                </el-button>
                <el-button class="op-btn" type="danger" plain :loading="busyId === row.id" @click="doPurge(row)">
                  彻底删除
                </el-button>
              </div>
            </template>
          </el-table-column>
        </el-table>

        <div class="foot-hint">
          共 {{ rows.length }} 条待清理记录 · 恢复后回到通知列表；彻底删除不可恢复
        </div>
      </el-card>
    </div>
  </AppLayout>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import AppLayout from '../components/AppLayout.vue'
import { noticeApi } from '../api/index.js'
import { formatDateTime, parseServerTime } from '../utils/time.js'

const router = useRouter()

const rows = ref([])
const loading = ref(false)
const busyId = ref(null)
const loadError = ref('')
const loadErrorHint = ref('')

/** 保留 3 天（增补 v2 第 18.3 节）；用于算「剩 N 天」提示 */
const RETAIN_DAYS = 3
const DAY_MS = 86400000

function leftDaysText(deletedAt) {
  const p = parseServerTime(deletedAt)
  if (!p) return ''
  const t = Date.UTC(p.y, p.mo - 1, p.d, p.h, p.mi)
  const shifted = new Date(Date.now() + 8 * 3600 * 1000)
  const now = Date.UTC(
    shifted.getUTCFullYear(),
    shifted.getUTCMonth(),
    shifted.getUTCDate(),
    shifted.getUTCHours(),
    shifted.getUTCMinutes()
  )
  const left = RETAIN_DAYS * DAY_MS - (now - t)
  if (left <= 0) return '即将自动清除'
  const days = Math.ceil(left / DAY_MS)
  return `${days} 天后自动清除`
}

/** 把后端/网络错误翻译成中文人话，避免白屏 */
function explain(e) {
  const status = e?.status
  const code = e?.code
  if (status === 403 || code === 403) {
    return { msg: '没有权限访问回收站', hint: '回收站仅中心级（HQ）与管理员（ADMIN）可用，请用有权限的账号登录。' }
  }
  if (status === 404 || code === 404 || /404|不存在/.test(e?.message || '')) {
    return {
      msg: '回收站接口暂不可用（服务端尚未部署）',
      hint: '该功能依赖后端 /api/notices/recycle，接口就绪后刷新即可；删除按钮已按契约改为「放入回收站」。'
    }
  }
  if (status === 401 || code === 401) {
    return { msg: '登录状态已失效', hint: '请重新登录后再打开回收站。' }
  }
  return { msg: `回收站加载失败：${e?.message || '未知错误'}`, hint: '稍后点「重新加载」重试；若持续失败请找管理员确认服务端状态。' }
}

async function load() {
  loading.value = true
  loadError.value = ''
  try {
    const res = await noticeApi.recycleList()
    // 兼容两种信封：直接给数组，或包一层 {items:[]}
    rows.value = Array.isArray(res) ? res : Array.isArray(res?.items) ? res.items : []
  } catch (e) {
    rows.value = []
    const { msg, hint } = explain(e)
    loadError.value = msg
    loadErrorHint.value = hint
  } finally {
    loading.value = false
  }
}

async function doRestore(row) {
  busyId.value = row.id
  try {
    await noticeApi.restore(row.id)
    ElMessage.success(`已恢复「${row.title}」，可在通知列表查看`)
    await load()
  } catch (e) {
    const { msg } = explain(e)
    ElMessage.error(e?.status === 404 || e?.code === 404 ? '恢复失败：接口暂不可用（服务端尚未部署）' : msg)
  } finally {
    busyId.value = null
  }
}

async function doPurge(row) {
  try {
    await ElMessageBox.confirm(
      `确认彻底删除「${row.title}」？\n彻底删除后不可恢复，该通知与其时间节点、各接收单位状态会一并清除。`,
      '彻底删除（不可恢复）',
      { confirmButtonText: '确认彻底删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch (e) {
    return
  }
  busyId.value = row.id
  try {
    await noticeApi.purgeOne(row.id)
    ElMessage.success('已彻底删除')
    await load()
  } catch (e) {
    const { msg } = explain(e)
    ElMessage.error(e?.status === 404 || e?.code === 404 ? '彻底删除失败：接口暂不可用（服务端尚未部署）' : msg)
  } finally {
    busyId.value = null
  }
}

function goList() {
  router.push('/notices')
}

onMounted(load)
</script>

<style scoped>
.card {
  border-radius: 10px;
}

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

.retain-tip {
  margin-bottom: 14px;
  font-size: 19px;
}

.err-tip {
  margin-bottom: 14px;
  font-size: 17px;
}

.title-line {
  font-size: 19px;
  font-weight: 700;
  line-height: 1.6;
  color: #1f2329;
  word-break: break-word;
}

.left-days {
  margin-top: 2px;
  font-size: 16px;
  line-height: 1.5;
  color: #c25e00;
}

.ops {
  display: flex;
  gap: 8px;
  flex-wrap: nowrap;
  align-items: center;
}

.ops :deep(.el-button + .el-button) {
  margin-left: 0;
}

.foot-hint {
  padding: 12px 2px 8px;
  font-size: 16px;
  color: #5b6472;
}

.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  padding: 30px 12px 26px;
}

.empty-icon {
  width: 64px;
  height: 64px;
  color: #c3cbd8;
}

.empty-text {
  font-size: 21px;
  font-weight: 700;
  color: #1f2329;
}

.empty-hint {
  max-width: 620px;
  font-size: 17px;
  line-height: 1.7;
  color: #5b6472;
  text-align: center;
}
</style>
