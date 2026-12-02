<template>
  <AppLayout>
    <div class="page-wrap">
      <el-card shadow="never" v-loading="loading">
        <template #header>
          <div class="head">
            <span class="head-title">账号管理</span>
            <div>
              <el-button @click="load">刷新</el-button>
              <el-button type="primary" @click="openCreate">+ 新增账号</el-button>
            </div>
          </div>
        </template>

        <el-table :data="users" border row-key="id" empty-text="暂无账号">
          <el-table-column label="ID" prop="id" width="80" align="center" />
          <el-table-column label="用户名" prop="username" min-width="140" />
          <el-table-column label="姓名" min-width="150">
            <template #default="{ row }">{{ row.displayName || '—' }}</template>
          </el-table-column>
          <el-table-column label="角色" width="130">
            <template #default="{ row }">
              <el-tag :type="roleType(row.role)" effect="plain">{{ roleText(row.role) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="单位" min-width="140">
            <template #default="{ row }">{{ orgName(row.orgId) }}</template>
          </el-table-column>
          <el-table-column label="启用" width="110" align="center">
            <template #default="{ row }">
              <el-switch :model-value="row.enabled !== false" :loading="busyId === row.id" @change="(v) => toggleEnabled(row, v)" />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="250" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
              <el-button link type="primary" @click="openPassword(row)">改密码</el-button>
              <el-button link type="danger" @click="doDelete(row)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-card>

      <!-- 新增/编辑 -->
      <el-dialog v-model="editVisible" :title="editingId ? '编辑账号' : '新增账号'" width="560px">
        <el-form :model="editForm" label-width="112px">
          <el-form-item label="用户名" required>
            <el-input v-model="editForm.username" :disabled="!!editingId" maxlength="50" placeholder="登录名，唯一" />
          </el-form-item>
          <el-form-item :label="editingId ? '重置密码' : '密码'" :required="!editingId">
            <el-input
              v-model="editForm.password"
              type="password"
              show-password
              :placeholder="editingId ? '留空表示不改密码' : '初始密码'"
            />
          </el-form-item>
          <el-form-item label="姓名">
            <el-input v-model="editForm.displayName" maxlength="50" placeholder="显示名，如 一部值班员" />
          </el-form-item>
          <el-form-item label="角色" required>
            <el-select v-model="editForm.role" style="width: 220px" @change="onRoleChange">
              <el-option label="ADMIN（管理员）" value="ADMIN" />
              <el-option label="HQ（中心）" value="HQ" />
              <el-option label="DEPT（部门）" value="DEPT" />
              <!-- 增补 v2 第 31.4 节：只读访客账号；第 33.1 节起必须选归属单位 -->
              <el-option label="GUEST（访客，只读）" value="GUEST" />
            </el-select>
          </el-form-item>
          <!-- 增补 v2 第 33.1 / 33.3 节：访客必须指定归属单位（中心 / 一部 / 二部 / 技术组），
               归属决定可见范围：中心级＝全中心、部门级＝本连、技术组＝本技术组（含参会任务统计表）。 -->
          <el-form-item v-if="isVisitorRole" label="归属单位" required>
            <el-select
              v-model="editForm.orgId"
              placeholder="必选：中心 / 一部 / 二部 / 技术组"
              style="width: 260px"
              data-testid="visitor-org-select"
            >
              <el-option v-for="o in orgOptions" :key="o.id" :label="`${o.name}（id=${o.id}）`" :value="o.id" />
            </el-select>
            <div class="form-hint">访客的归属单位决定其可见范围：中心＝全部、连＝本连、技术组＝本技术组。</div>
          </el-form-item>
          <el-form-item v-else label="单位">
            <el-select v-model="editForm.orgId" clearable placeholder="ADMIN 可不选" style="width: 260px">
              <el-option v-for="o in orgOptions" :key="o.id" :label="`${o.name}（id=${o.id}）`" :value="o.id" />
            </el-select>
          </el-form-item>
          <el-form-item label="启用">
            <el-switch v-model="editForm.enabled" />
          </el-form-item>
        </el-form>
        <template #footer>
          <el-button @click="editVisible = false">取消</el-button>
          <el-button type="primary" :loading="saving" @click="saveEdit">保存</el-button>
        </template>
      </el-dialog>

      <!-- 改密码 -->
      <el-dialog v-model="pwdVisible" title="修改密码" width="460px">
        <el-form :model="pwdForm" label-width="96px">
          <el-form-item label="账号">
            <span>{{ pwdUser?.username }}</span>
          </el-form-item>
          <el-form-item label="新密码" required>
            <el-input v-model="pwdForm.password" type="password" show-password placeholder="请输入新密码" />
          </el-form-item>
          <el-form-item label="确认密码" required>
            <el-input v-model="pwdForm.confirm" type="password" show-password placeholder="再输入一次" />
          </el-form-item>
        </el-form>
        <template #footer>
          <el-button @click="pwdVisible = false">取消</el-button>
          <el-button type="primary" :loading="saving" @click="savePassword">保存</el-button>
        </template>
      </el-dialog>
    </div>
  </AppLayout>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import AppLayout from '../components/AppLayout.vue'
import { orgApi, userApi } from '../api/index.js'

const users = ref([])
const orgOptions = ref([])
const loading = ref(false)
const saving = ref(false)
const busyId = ref(null)

const editVisible = ref(false)
const editingId = ref(null)
const editForm = reactive({ username: '', password: '', displayName: '', role: 'DEPT', orgId: null, enabled: true })

/** 增补 v2 第 33.1 节：访客必须选归属单位，表单切换角色时同步切换「归属单位 / 单位」两套字段 */
const isVisitorRole = computed(() => editForm.role === 'GUEST')

const pwdVisible = ref(false)
const pwdUser = ref(null)
const pwdForm = reactive({ password: '', confirm: '' })

function roleText(role) {
  return { ADMIN: '管理员', HQ: '中心', DEPT: '部门', GUEST: '访客' }[role] || role
}function roleType(role) {
  return { ADMIN: 'danger', HQ: 'warning', DEPT: 'primary', GUEST: 'info' }[role] || 'info'
}
function orgName(orgId) {
  if (orgId === null || orgId === undefined) return '—'
  const o = orgOptions.value.find((x) => x.id === orgId)
  return o ? o.name : `orgId=${orgId}`
}

async function load() {
  loading.value = true
  try {
    const res = await userApi.list()
    users.value = Array.isArray(res) ? res : res?.items || []
  } catch (e) {
    ElMessage.error(e?.message || '加载账号列表失败')
  } finally {
    loading.value = false
  }
}

async function loadOrgs() {
  try {
    const res = await orgApi.list()
    orgOptions.value = Array.isArray(res) ? res : res?.items || []
  } catch (e) {
    ElMessage.warning(`单位列表加载失败：${e?.message || '未知错误'}`)
  }
}

function resetEditForm(row) {
  editForm.username = row?.username || ''
  editForm.password = ''
  editForm.displayName = row?.displayName || ''
  editForm.role = row?.role || 'DEPT'
  editForm.orgId = row?.orgId === undefined ? null : row.orgId
  editForm.enabled = row?.enabled !== false
}

function openCreate() {
  editingId.value = null
  resetEditForm(null)
  editVisible.value = true
}

/**
 * 增补 v2 第 33.1 节：切到访客时清空单位，强制重新选「归属单位」——
 * 免得把之前给别的角色选的值原样带过去，让归属看起来选过了。
 */
function onRoleChange(role) {
  if (role === 'GUEST') editForm.orgId = null
}

function openEdit(row) {
  editingId.value = row.id
  resetEditForm(row)
  editVisible.value = true
}

async function saveEdit() {
  if (!editForm.username.trim()) {
    ElMessage.warning('请填写用户名')
    return
  }
  if (!editingId.value && !editForm.password) {
    ElMessage.warning('请填写初始密码')
    return
  }
  // 增补 v2 第 33.1 节：访客必须选归属单位（前端拦截；后端同样返回 code=400）
  if (isVisitorRole.value && (editForm.orgId === null || editForm.orgId === undefined || editForm.orgId === '')) {
    ElMessage.warning('访客账号必须选择归属单位（中心 / 一部 / 二部 / 技术组）')
    return
  }
  const payload = {
    username: editForm.username.trim(),
    displayName: editForm.displayName,
    role: editForm.role,
    orgId: editForm.orgId,
    enabled: editForm.enabled
  }
  // 契约：PUT /api/users/{id} 密码为空表示不改
  if (editForm.password) payload.password = editForm.password

  saving.value = true
  try {
    if (editingId.value) await userApi.update(editingId.value, payload)
    else await userApi.create(payload)
    ElMessage.success('已保存')
    editVisible.value = false
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '保存失败')
  } finally {
    saving.value = false
  }
}

async function toggleEnabled(row, value) {
  busyId.value = row.id
  try {
    await userApi.update(row.id, {
      username: row.username,
      displayName: row.displayName,
      role: row.role,
      orgId: row.orgId === undefined ? null : row.orgId,
      enabled: value
    })
    row.enabled = value
    ElMessage.success(value ? '已启用' : '已停用')
  } catch (e) {
    ElMessage.error(e?.message || '操作失败')
  } finally {
    busyId.value = null
  }
}

function openPassword(row) {
  pwdUser.value = row
  pwdForm.password = ''
  pwdForm.confirm = ''
  pwdVisible.value = true
}

async function savePassword() {
  if (!pwdForm.password) {
    ElMessage.warning('请输入新密码')
    return
  }
  if (pwdForm.password !== pwdForm.confirm) {
    ElMessage.warning('两次输入的密码不一致')
    return
  }
  saving.value = true
  try {
    await userApi.update(pwdUser.value.id, {
      username: pwdUser.value.username,
      displayName: pwdUser.value.displayName,
      role: pwdUser.value.role,
      orgId: pwdUser.value.orgId === undefined ? null : pwdUser.value.orgId,
      enabled: pwdUser.value.enabled !== false,
      password: pwdForm.password
    })
    ElMessage.success('密码已修改')
    pwdVisible.value = false
  } catch (e) {
    ElMessage.error(e?.message || '修改失败')
  } finally {
    saving.value = false
  }
}

async function doDelete(row) {
  try {
    await ElMessageBox.confirm(`确认删除账号「${row.username}」？`, '删除账号', {
      confirmButtonText: '确认删除',
      cancelButtonText: '取消',
      type: 'warning'
    })
  } catch (e) {
    return
  }
  try {
    await userApi.remove(row.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '删除失败')
  }
}

onMounted(async () => {
  await loadOrgs()
  await load()
})
</script>

<style scoped>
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

/* 归属单位说明：16px（第 11 节次要文字下限 15px） */
.form-hint {
  margin-top: 6px;
  font-size: 16px;
  line-height: 1.6;
  color: #6b7381;
  white-space: normal;
}
</style>
