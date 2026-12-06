<template>
  <AppLayout>
    <div class="page-wrap">
      <el-card shadow="never" class="card" body-style="padding: 16px 18px 18px">
        <!-- 顶部：标题 + 筛选 + 操作 -->
        <div class="bar">
          <div class="bar-left">
            <span class="page-title">近期事项</span>
            <span class="muted">本单位梳理的重点事项，用于应对抽查</span>
          </div>
          <div class="bar-right">
            <el-button :loading="loading" data-testid="recent-refresh" @click="load">刷新</el-button>
            <el-button
              v-if="canEdit"
              type="primary"
              data-testid="recent-add"
              @click="openForm(null)"
              >+ 新增事项</el-button
            >
          </div>
        </div>

        <!-- 状态分段：在办 / 已归档（：不按时间过滤，靠手动归档） -->
        <div class="phase-seg" data-testid="recent-seg">
          <button
            v-for="p in PHASES"
            :key="p.value"
            type="button"
            :class="['seg-btn', { on: archivedFilter === p.value }]"
            :data-testid="`recent-seg-${p.value}`"
            @click="switchPhase(p.value)"
          >
            {{ p.label }}
          </button>
        </div>

        <!-- 筛选条 -->
        <div class="filters" data-testid="recent-filters">
          <el-select v-model="categoryFilter" placeholder="分类" clearable class="f-sel" @change="load">
            <el-option v-for="c in categoryOptions" :key="c" :label="c" :value="c" />
          </el-select>
          <el-select v-model="progressFilter" placeholder="落实情况" clearable class="f-sel" @change="load">
            <el-option v-for="p in PROGRESS_OPTIONS" :key="p.value" :label="p.label" :value="p.value" />
          </el-select>
          <el-input
            v-model="keyword"
            placeholder="搜索标题 / 内容 / 应对要点"
            clearable
            class="f-kw"
            @keyup.enter="load"
            @clear="load"
          />
          <el-button :loading="loading" @click="load">查询</el-button>
          <span class="muted total" data-testid="recent-total">共 {{ items.length }} 条</span>
        </div>

        <!-- 列表 -->
        <el-table
          v-loading="loading"
          :data="items"
          border
          stripe
          class="recent-table"
          data-testid="recent-table"
          empty-text="还没有事项，点右上角新增"
        >
          <el-table-column label="日期" prop="itemDate" width="130" />
          <el-table-column label="标题" prop="title" min-width="220">
            <template #default="{ row }">
              <span class="t-title" :data-testid="`recent-title-${row.id}`">{{ row.title }}</span>
            </template>
          </el-table-column>
          <el-table-column label="分类" prop="category" width="110">
            <template #default="{ row }">{{ row.category || '—' }}</template>
          </el-table-column>
          <el-table-column label="落实情况" width="120" align="center">
            <template #default="{ row }">
              <span :class="['pg-pill', 'pg-' + String(row.progress || 'PENDING').toLowerCase()]">
                {{ row.progressText || textOfProgress(row.progress) }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="应对要点" prop="keyPoints" min-width="240">
            <template #default="{ row }">
              <div class="pre-wrap clamp2">{{ row.keyPoints || '—' }}</div>
            </template>
          </el-table-column>
          <el-table-column label="内容摘要" prop="content" min-width="240">
            <template #default="{ row }">
              <div class="pre-wrap clamp2">{{ row.content || '—' }}</div>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="230" fixed="right">
            <template #default="{ row }">
              <div v-if="canEdit" class="ops">
                <el-button link type="primary" :data-testid="`recent-edit-${row.id}`" @click="openForm(row)"
                  >编辑</el-button
                >
                <el-button
                  link
                  type="warning"
                  :data-testid="`recent-archive-${row.id}`"
                  @click="toggleArchive(row)"
                  >{{ row.archived ? '恢复' : '归档' }}</el-button
                >
                <el-button link type="danger" :data-testid="`recent-del-${row.id}`" @click="remove(row)"
                  >删除</el-button
                >
              </div>
              <span v-else class="muted">只读</span>
            </template>
          </el-table-column>
        </el-table>
      </el-card>

      <!-- 新增 / 编辑弹窗 -->
      <el-dialog
        v-model="formVisible"
        :title="form.id ? '编辑事项' : '新增事项'"
        width="720px"
        top="6vh"
        destroy-on-close
        data-testid="recent-form-dialog"
      >
        <el-form label-width="92px" label-position="right">
          <el-form-item label="标题" required>
            <el-input v-model="form.title" maxlength="200" show-word-limit placeholder="事项标题" data-testid="recent-form-title" />
          </el-form-item>
          <el-form-item label="分类">
            <el-input v-model="form.category" maxlength="32" placeholder="如：军事 / 政工 / 后勤" data-testid="recent-form-category" />
          </el-form-item>
          <el-form-item label="日期">
            <el-date-picker
              v-model="form.itemDate"
              type="date"
              value-format="YYYY-MM-DD"
              placeholder="选择日期"
              style="width: 100%"
              data-testid="recent-form-date"
            />
          </el-form-item>
          <el-form-item label="落实情况">
            <el-select v-model="form.progress" style="width: 100%" data-testid="recent-form-progress">
              <el-option v-for="p in PROGRESS_OPTIONS" :key="p.value" :label="p.label" :value="p.value" />
            </el-select>
          </el-form-item>
          <el-form-item label="应对要点">
            <el-input
              v-model="form.keyPoints"
              type="textarea"
              :rows="4"
              maxlength="1000"
              show-word-limit
              placeholder="抽查时怎么答：已做了什么、谁负责、进度如何"
              data-testid="recent-form-keypoints"
            />
          </el-form-item>
          <el-form-item label="内容">
            <el-input
              v-model="form.content"
              type="textarea"
              :rows="6"
              maxlength="2000"
              show-word-limit
              placeholder="事项的完整说明（可留空）"
              data-testid="recent-form-content"
            />
          </el-form-item>
        </el-form>
        <template #footer>
          <el-button @click="formVisible = false">取消</el-button>
          <el-button type="primary" :loading="saving" data-testid="recent-form-save" @click="save">保存</el-button>
        </template>
      </el-dialog>
    </div>
  </AppLayout>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import AppLayout from '../components/AppLayout.vue'
import { recentItemApi } from '../api/index.js'
import { useAuthStore } from '../stores/auth.js'

const auth = useAuthStore()

const PHASES = [
  { value: '0', label: '在办' },
  { value: '1', label: '已归档' }
]
const PROGRESS_OPTIONS = [
  { value: 'PENDING', label: '未落实' },
  { value: 'DOING', label: '落实中' },
  { value: 'DONE', label: '已落实' }
]

/** ：中心 / 部门 / 技术组可写；领导（GUEST）只读 */
const canEdit = computed(() => auth.isCamp || auth.isUnit)

const archivedFilter = ref('0')
const categoryFilter = ref('')
const progressFilter = ref('')
const keyword = ref('')
const items = ref([])
const allCategories = ref([])
const loading = ref(false)

const categoryOptions = computed(() => allCategories.value.filter(Boolean))

const formVisible = ref(false)
const saving = ref(false)
const form = reactive({
  id: null,
  title: '',
  category: '',
  itemDate: '',
  progress: 'PENDING',
  keyPoints: '',
  content: ''
})

function textOfProgress(v) {
  return PROGRESS_OPTIONS.find((p) => p.value === v)?.label || '未落实'
}

function params() {
  return {
    archived: archivedFilter.value,
    category: categoryFilter.value || undefined,
    progress: progressFilter.value || undefined,
    keyword: keyword.value.trim() || undefined
  }
}

async function load() {
  loading.value = true
  try {
    const res = await recentItemApi.list(params())
    const list = Array.isArray(res) ? res : res?.items || []
    items.value = list
    // 分类下拉：用当前结果里的分类去重（够用且不需要额外接口）
    const set = new Set(allCategories.value)
    list.forEach((r) => {
      if (r.category) set.add(r.category)
    })
    allCategories.value = [...set]
  } catch (e) {
    ElMessage.error(e?.message || '加载近期事项失败')
    items.value = []
  } finally {
    loading.value = false
  }
}

function switchPhase(v) {
  if (archivedFilter.value === v) return
  archivedFilter.value = v
  load()
}

function openForm(row) {
  if (row) {
    form.id = row.id
    form.title = row.title || ''
    form.category = row.category || ''
    form.itemDate = row.itemDate || ''
    form.progress = row.progress || 'PENDING'
    form.keyPoints = row.keyPoints || ''
    form.content = row.content || ''
  } else {
    form.id = null
    form.title = ''
    form.category = ''
    form.itemDate = new Date().toISOString().slice(0, 10)
    form.progress = 'PENDING'
    form.keyPoints = ''
    form.content = ''
  }
  formVisible.value = true
}

async function save() {
  if (saving.value) return
  const title = form.title.trim()
  if (!title) {
    ElMessage.warning('标题不能为空')
    return
  }
  saving.value = true
  const body = {
    title,
    category: form.category.trim(),
    itemDate: form.itemDate || undefined,
    progress: form.progress,
    keyPoints: form.keyPoints,
    content: form.content
  }
  try {
    if (form.id) await recentItemApi.update(form.id, body)
    else await recentItemApi.create(body)
    ElMessage.success(form.id ? '已保存' : '已新增')
    formVisible.value = false
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '保存失败')
  } finally {
    saving.value = false
  }
}

async function toggleArchive(row) {
  try {
    await recentItemApi.setArchived(row.id, !row.archived)
    ElMessage.success(row.archived ? '已恢复' : '已归档')
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '操作失败')
  }
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(`确认删除「${row.title}」？删除后不可恢复。`, '删除事项', { type: 'warning' })
  } catch {
    return
  }
  try {
    await recentItemApi.remove(row.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '删除失败')
  }
}

onMounted(load)
</script>

<style scoped>
.page-wrap {
  padding: 14px 16px 24px;
}

.card {
  border-radius: 10px;
}

.bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}

.bar-left {
  display: flex;
  align-items: baseline;
  gap: 10px;
}

.bar-right {
  display: flex;
  align-items: center;
  gap: 8px;
}

.page-title {
  font-size: 22px;
  font-weight: 700;
  color: #1f4e79;
}

.phase-seg {
  display: inline-flex;
  gap: 6px;
  padding: 4px;
  background: #f2f5f9;
  border-radius: 999px;
  margin-bottom: 12px;
}

.seg-btn {
  border: none;
  background: transparent;
  padding: 6px 18px;
  border-radius: 999px;
  font-size: 16px;
  font-family: inherit;
  color: #4a6b8a;
  cursor: pointer;
  transition: background-color 0.15s ease, color 0.15s ease;
}

.seg-btn.on {
  background: #1f4e79;
  color: #fff;
  font-weight: 600;
}

.filters {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}

.f-sel {
  width: 150px;
}

.f-kw {
  width: 260px;
}

.total {
  margin-left: auto;
}

.recent-table {
  width: 100%;
}

.t-title {
  font-weight: 600;
  color: #1f2329;
}

.ops {
  display: flex;
  align-items: center;
  gap: 4px;
}

.pg-pill {
  display: inline-block;
  padding: 2px 12px;
  border-radius: 999px;
  font-size: 15px;
  font-weight: 600;
  white-space: nowrap;
}

.pg-pending {
  background: #f4f5f7;
  color: #6b7484;
}

.pg-doing {
  background: #fff3e6;
  color: #c25e00;
}

.pg-done {
  background: #e7f7ed;
  color: #1a7f45;
}

.pre-wrap {
  white-space: pre-wrap;
  word-break: break-word;
}

.clamp2 {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
</style>
