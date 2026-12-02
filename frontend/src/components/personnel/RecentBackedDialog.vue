<template>
  <el-dialog
    :model-value="modelValue"
    title="最近归队（近 30 天）"
    width="1200px"
    append-to-body
    class="recent-backed-dialog"
    data-testid="recent-backed-dialog"
    @update:model-value="(v) => emit('update:modelValue', v)"
    @open="load"
  >
    <div class="rb-tip">
      近 30 天内做过「归队确认」的记录。撤销后该记录会重新回到在位状态列表，人员「当前状态」也随之恢复。
    </div>

    <el-alert
      v-if="error"
      class="rb-alert"
      type="error"
      :closable="false"
      show-icon
      :title="`最近归队加载失败：${error}`"
    >
      <el-button link type="primary" data-testid="recent-backed-retry" @click="load">重试</el-button>
    </el-alert>

    <div v-if="!error && !loading && !items.length" class="rb-empty" data-testid="recent-backed-empty">
      近 30 天没有归队记录
    </div>

    <el-table
      v-else-if="!error"
      v-loading="loading"
      :data="items"
      border
      size="small"
      class="rb-table"
      data-testid="recent-backed-table"
    >
      <el-table-column prop="personName" label="姓名" width="82" />
      <el-table-column prop="position" label="部职别" width="96" />
      <el-table-column prop="typeText" label="类型" width="110" />
      <el-table-column prop="location" label="地点" min-width="100" />
      <el-table-column label="离队" width="142">
        <template #default="{ row }">{{ fmt(row.leaveTime) }}</template>
      </el-table-column>
      <el-table-column label="归队" width="142">
        <template #default="{ row }">{{ fmt(row.returnTime) }}</template>
      </el-table-column>
      <el-table-column label="确认时间" width="146">
        <template #default="{ row }">{{ fmt(row.backedAt) }}</template>
      </el-table-column>
      <el-table-column label="确认人" width="100">
        <template #default="{ row }">{{ row.backedByName || '—' }}</template>
      </el-table-column>
      <el-table-column prop="orgName" label="单位" width="88" />
      <el-table-column label="操作" width="104" align="center">
        <template #default="{ row }">
          <el-button
            type="warning"
            link
            :loading="unbackingId === row.id"
            data-testid="recent-backed-unback"
            @click="unback(row)"
          >撤销归队</el-button>
        </template>
      </el-table-column>
    </el-table>

    <template #footer>
      <el-button data-testid="recent-backed-close" @click="emit('update:modelValue', false)">关闭</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
/**
 * 最近归队（增补 v2 §45.2）：近 30 天 backed=1 的记录，按确认时间倒序，
 * 每条右侧可「撤销归队」（§45.1）。
 *
 * 数据全部来自 `GET /api/person-status/backed?days=30&orgId=`，前端不再拿主列表反推。
 */
import { ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { personStatusApi } from '../../api/index.js'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  /** 单位跟随主界面筛选（''＝全部） */
  orgId: { type: [String, Number], default: '' }
})
const emit = defineEmits(['update:modelValue', 'changed'])

const loading = ref(false)
const error = ref('')
const items = ref([])
const unbackingId = ref(null)

function fmt(v) {
  const s = String(v || '')
  return s ? s.replace('T', ' ').slice(0, 16) : '—'
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const res = await personStatusApi.backed({
      days: 30,
      orgId: props.orgId === '' || props.orgId === null || props.orgId === undefined ? undefined : props.orgId
    })
    items.value = Array.isArray(res?.items) ? res.items : Array.isArray(res) ? res : []
  } catch (e) {
    error.value = e?.message || '接口不可用'
    items.value = []
  } finally {
    loading.value = false
  }
}

async function unback(row) {
  try {
    await ElMessageBox.confirm(
      `撤销「${row.personName || '该人员'}」的归队确认？撤销后该记录重新回到在位状态列表。`,
      '撤销归队',
      { type: 'warning', confirmButtonText: '撤销归队', cancelButtonText: '取消' }
    )
  } catch (e) {
    return
  }
  unbackingId.value = row.id
  try {
    await personStatusApi.unback(row.id)
    items.value = items.value.filter((r) => String(r.id) !== String(row.id))
    ElMessage.success('已撤销归队')
    emit('changed')
  } catch (e) {
    ElMessage.error(`撤销失败：${e?.message || '未知错误'}`)
  } finally {
    unbackingId.value = null
  }
}

defineExpose({ load, items })
</script>

<style scoped>
.rb-tip {
  font-size: 16px;
  color: #4e5969;
  line-height: 1.7;
  margin-bottom: 10px;
}

.rb-alert {
  margin-bottom: 10px;
}

.rb-empty {
  padding: 26px 0;
  text-align: center;
  font-size: 18px;
  color: #6b7480;
}

.rb-table {
  width: 100%;
}

.rb-table :deep(.el-table__cell) {
  padding: 8px 4px;
}
</style>

<style>
/* append-to-body 后 scoped 失效：限高内部滚动，1366×768 不顶出屏幕 */
.el-dialog.recent-backed-dialog .el-dialog__body {
  max-height: 62vh;
  overflow-y: auto;
  padding: 12px 20px;
}
</style>
