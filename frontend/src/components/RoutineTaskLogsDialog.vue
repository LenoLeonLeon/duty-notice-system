<template>
  <!-- 增补 v2 §49.3：经常性工作的完成历史（最近 5 次），表格列 = 约定日期 / 完成时间 / 完成人 / 标题 -->
  <el-dialog
    :model-value="modelValue"
    :title="title"
    width="760px"
    append-to-body
    destroy-on-close
    data-testid="rt-logs-dialog"
    @update:model-value="(v) => emit('update:modelValue', v)"
    @open="load"
  >
    <div v-if="errorMsg" class="rtl-error" data-testid="rt-logs-error">{{ errorMsg }}</div>

    <el-table
      v-loading="loading"
      :data="items"
      size="default"
      class="rtl-table"
      data-testid="rt-logs-table"
      empty-text="还没有完成记录"
    >
      <el-table-column prop="dueDate" label="约定日期" width="140" />
      <el-table-column prop="doneAt" label="完成时间" width="200" />
      <el-table-column prop="doneBy" label="完成人" width="150" />
      <el-table-column prop="title" label="标题" min-width="200" show-overflow-tooltip />
    </el-table>

    <div class="rtl-tip" data-testid="rt-logs-tip">
      每次点「完成本期」记一条，最多显示最近 {{ limit }} 条
    </div>
  </el-dialog>
</template>

<script setup>
import { computed, ref } from 'vue'
import { routineTaskApi } from '../api/index.js'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  /** 当前行的任务（要 id / title） */
  task: { type: Object, default: null }
})

const emit = defineEmits(['update:modelValue'])

const limit = 5
const loading = ref(false)
const errorMsg = ref('')
const items = ref([])
const taskTitle = ref('')

const title = computed(() => `完成记录${taskTitle.value ? ' · ' + taskTitle.value : ''}`)

function normalize(list) {
  if (Array.isArray(list)) return list
  if (list && Array.isArray(list.items)) return list.items
  return []
}

async function load() {
  const id = props.task && props.task.id
  taskTitle.value = (props.task && props.task.title) || ''
  items.value = []
  errorMsg.value = ''
  if (!id) return
  loading.value = true
  try {
    const data = await routineTaskApi.logs(id, limit)
    items.value = normalize(data)
    if (data && data.title) taskTitle.value = data.title
  } catch (e) {
    const msg = (e && e.message) || '未知错误'
    errorMsg.value = /404/.test(msg)
      ? '完成记录接口尚未就绪（后端 /api/routine-tasks/{id}/logs 未部署）'
      : `加载完成记录失败：${msg}`
  } finally {
    loading.value = false
  }
}

defineExpose({ load })
</script>

<style scoped>
.rtl-table :deep(.el-table__cell),
.rtl-table :deep(.el-table__empty-text) {
  font-size: 17px;
}

.rtl-error {
  margin: 0 0 12px;
  padding: 10px 14px;
  font-size: 17px;
  line-height: 1.6;
  color: #a35300;
  background: #fff7e6;
  border: 1px solid #ffd8a8;
  border-radius: 8px;
}

.rtl-tip {
  margin-top: 10px;
  font-size: 16px;
  color: #8d95a3;
}
</style>
