<template>
  <div class="login-page">
    <div class="login-box">
      <h1 class="title">值班通知系统</h1>
      <p class="subtitle">请使用账号密码登录</p>

      <el-alert v-if="errorMsg" :title="errorMsg" type="error" show-icon :closable="false" class="err" />

      <el-form :model="form" label-width="72px" @submit.prevent="onSubmit">
        <el-form-item label="用户名">
          <el-input v-model="form.username" placeholder="请输入用户名" autocomplete="username" @keyup.enter="onSubmit" />
        </el-form-item>
        <el-form-item label="密码">
          <el-input
            v-model="form.password"
            type="password"
            placeholder="请输入密码"
            show-password
            autocomplete="current-password"
            @keyup.enter="onSubmit"
          />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="loading" class="submit" @click="onSubmit">登 录</el-button>
        </el-form-item>
      </el-form>

      <div class="hint">
        账号：admin / yuser / l1user / l2user / juser ，初始密码 123456
      </div>
    </div>
  </div>
</template>

<script setup>
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '../stores/auth.js'

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()

const form = reactive({ username: '', password: '' })
const loading = ref(false)
const errorMsg = ref('')

async function onSubmit() {
  if (loading.value) return
  errorMsg.value = ''
  if (!form.username.trim()) {
    errorMsg.value = '请输入用户名'
    return
  }
  if (!form.password) {
    errorMsg.value = '请输入密码'
    return
  }
  loading.value = true
  try {
    const user = await auth.login(form.username.trim(), form.password)
    ElMessage.success(`登录成功：${user?.displayName || form.username}`)
    const redirect = route.query.redirect
    // 领导（访客）登录后默认落到「通知态势」，其它角色仍进通知列表
    const home = auth.isVisitor ? '/notice-dashboard' : '/notices'
    router.replace(typeof redirect === 'string' && redirect ? redirect : home)
  } catch (e) {
    // 明确错误提示（后端 message 直接透出）
    errorMsg.value = e?.message || '登录失败，请检查用户名或密码'
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.login-page {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  background: #f2f3f5;
}

.login-box {
  width: 460px;
  background: #fff;
  border-radius: 10px;
  padding: 32px 34px 24px;
  box-shadow: 0 6px 24px rgba(0, 0, 0, 0.08);
}

.title {
  margin: 0 0 6px;
  font-size: 26px;
  font-weight: 700;
  text-align: center;
  color: #1f4e79;
}

.subtitle {
  margin: 0 0 22px;
  text-align: center;
  color: #909399;
  font-size: 16px;
}

.err {
  margin-bottom: 16px;
}

.submit {
  width: 100%;
  font-size: 19px;
  height: 44px;
}

.hint {
  margin-top: 8px;
  text-align: center;
  color: #7a8290;
  font-size: 16px;
  line-height: 1.75;
}
</style>
