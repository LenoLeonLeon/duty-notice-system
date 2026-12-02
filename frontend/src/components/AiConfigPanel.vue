<template>
  <el-card shadow="never" class="ai-card" v-loading="loading">
    <template #header>
      <div class="head">
        <span class="section-title">AI 配置</span>
        <el-button @click="load">重新加载</el-button>
      </div>
    </template>

    <el-form :model="form" label-width="130px" style="max-width: 760px">
      <el-form-item label="启用 AI 识别">
        <el-switch v-model="form.enabled" />
        <span class="hint" style="margin-left: 12px">关闭时录入页「AI 识别」走本地正则兜底（source=fallback）</span>
      </el-form-item>
      <el-form-item label="接口地址">
        <el-input v-model="form.baseUrl" placeholder="如 http://127.0.0.1:11434（不带 /v1）" />
        <div class="hint">实际请求：{baseUrl}/v1/chat/completions（OpenAI 兼容协议）</div>
      </el-form-item>
      <el-form-item label="模型名">
        <el-input v-model="form.model" placeholder="如 qwen3.6:35b，留空则视为未配置" />
      </el-form-item>
      <el-form-item label="协议模式">
        <el-select v-model="form.apiMode" style="width: 220px">
          <el-option label="openai" value="openai" />
        </el-select>
      </el-form-item>
      <el-form-item label="超时（秒）">
        <el-input-number v-model="form.timeoutSec" :min="1" :max="600" :step="5" />
      </el-form-item>
      <el-form-item>
        <el-button type="primary" :loading="saving" @click="save">保存配置</el-button>
        <el-button type="success" :loading="testing" @click="runTest">连通性测试</el-button>
      </el-form-item>
    </el-form>

    <el-alert
      v-if="testResult"
      :type="testOk ? 'success' : 'error'"
      :closable="true"
      show-icon
      class="test-alert"
      :title="testOk ? '连通性测试通过' : '连通性测试失败'"
    >
      <div class="test-line">
        <span>耗时：<b>{{ elapsedText }}</b></span>
        <span>模型：<b>{{ modelText }}</b></span>
        <span v-if="messageText">说明：{{ messageText }}</span>
      </div>
    </el-alert>

    <el-collapse v-if="testResult" class="raw-box">
      <el-collapse-item title="查看接口原始返回（便于排错）" name="raw">
        <pre class="pre-wrap raw">{{ prettyResult }}</pre>
      </el-collapse-item>
    </el-collapse>
  </el-card>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { aiConfigApi } from '../api/index.js'

// 从原 AdminAiView 抽出的 AI 配置面板（增补 v2 第 17.1 节）：
// 表单逻辑与字段一字不改，只把外层 AppLayout / 页标题去掉，供「系统维护」页内嵌。

const loading = ref(false)
const saving = ref(false)
const testing = ref(false)
const testResult = ref(null)

const form = reactive({
  baseUrl: 'http://127.0.0.1:11434',
  model: '',
  apiMode: 'openai',
  timeoutSec: 60,
  enabled: false
})

// 契约未固定 /ai-config/test 的返回体字段，这里做「已知字段优先 + 原样兜底」的宽松读取
function pick(obj, keys) {
  if (!obj || typeof obj !== 'object') return undefined
  for (const k of keys) {
    if (obj[k] !== undefined && obj[k] !== null && obj[k] !== '') return obj[k]
  }
  return undefined
}

const testOk = computed(() => {
  const r = testResult.value
  if (!r) return false
  const flag = pick(r, ['ok', 'success', 'connected', 'available'])
  if (flag !== undefined) return !!flag
  return !(r.error || r.message)
})

const elapsedText = computed(() => {
  const v = pick(testResult.value, ['elapsedMs', 'elapsed', 'durationMs', 'costMs', 'tookMs'])
  if (v === undefined) return '—'
  return typeof v === 'number' ? `${v} ms` : String(v)
})

const modelText = computed(() => {
  const v = pick(testResult.value, ['model', 'modelName', 'usedModel'])
  return v === undefined ? (form.model || '（未返回）') : String(v)
})

const messageText = computed(() => {
  const v = pick(testResult.value, ['message', 'error', 'detail', 'reason'])
  return v === undefined ? '' : String(v)
})

const prettyResult = computed(() => {
  try {
    return JSON.stringify(testResult.value, null, 2)
  } catch (e) {
    return String(testResult.value)
  }
})

async function load() {
  loading.value = true
  try {
    const res = await aiConfigApi.get()
    if (res) {
      form.baseUrl = res.baseUrl ?? form.baseUrl
      form.model = res.model ?? ''
      form.apiMode = res.apiMode || 'openai'
      form.timeoutSec = res.timeoutSec ?? 60
      form.enabled = !!res.enabled
    }
  } catch (e) {
    ElMessage.error(e?.message || '加载 AI 配置失败')
  } finally {
    loading.value = false
  }
}

async function save() {
  saving.value = true
  try {
    await aiConfigApi.update({
      baseUrl: form.baseUrl.trim(),
      model: form.model.trim(),
      apiMode: form.apiMode,
      timeoutSec: Number(form.timeoutSec) || 60,
      enabled: !!form.enabled
    })
    ElMessage.success('配置已保存')
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '保存失败')
  } finally {
    saving.value = false
  }
}

async function runTest() {
  testing.value = true
  testResult.value = null
  try {
    // 契约：真实发一次最小请求，回显耗时与模型名
    const res = await aiConfigApi.test()
    testResult.value = res === undefined || res === null ? { ok: true } : res
    ElMessage.success('测试完成')
  } catch (e) {
    testResult.value = { ok: false, message: e?.message || '测试请求失败' }
    ElMessage.error(e?.message || '测试失败')
  } finally {
    testing.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.section-title {
  font-size: 19px;
  font-weight: 700;
  line-height: 1.4;
}

.hint {
  font-size: 16px;
  color: #7a8290;
  line-height: 1.7;
}

.test-alert {
  margin-top: 16px;
}

.test-line {
  display: flex;
  gap: 22px;
  flex-wrap: wrap;
  font-size: 17px;
  margin-top: 6px;
}

.raw-box {
  margin-top: 10px;
}

.raw {
  margin: 0;
  font-size: 16px;
  max-height: 260px;
  overflow: auto;
  color: #4e5969;
}
</style>
