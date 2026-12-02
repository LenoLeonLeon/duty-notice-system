<template>
  <!-- 到点提醒没有界面，只做轮询与弹窗（增补 v2 第 25.5 节） -->
  <span class="reminder-watcher" aria-hidden="true"></span>
</template>

<script setup>
import { onMounted, onUnmounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElNotification } from 'element-plus'
import { noticeApi } from '../api/index.js'

// 契约 25.5：进入页面查一次 + 每 60 秒查一次
const POLL_MS = 60000

const router = useRouter()
/** 已弹过的 key：后端返回即置 fired=1，这里再按 id 去重兜底，避免 60 秒内重复弹 */
const shown = new Set()
let timer = null
let inFlight = false
let closed = false

function keyOf(r, index) {
  if (r && r.id !== undefined && r.id !== null) return `rid:${r.id}`
  return `nk:${r?.noticeId ?? r?.id}:${r?.remindAt ?? ''}:${index}`
}

function popOne(r) {
  const noticeId = r?.noticeId ?? r?.id ?? null
  const title = r?.title || r?.noticeTitle || '（无标题）'
  ElNotification({
    title: '值班提醒',
    message: `该处理通知了：${title}`,
    type: 'warning',
    duration: 0, // 不自动消失：提醒必须被人看见
    position: 'top-right',
    // 点击跳该通知详情（已在该详情页则不重复 push）
    onClick: () => {
      if (noticeId === null || noticeId === undefined) return
      const target = `/notices/${noticeId}`
      if (router.currentRoute.value.path !== target) router.push(target)
    },
    customClass: 'reminder-notice'
  })
}

async function check() {
  if (inFlight || closed) return
  inFlight = true
  try {
    const res = await noticeApi.dueReminders()
    const list = Array.isArray(res) ? res : res?.items || []
    if (!list.length) return
    list.forEach((r, i) => {
      const k = keyOf(r, i)
      if (shown.has(k)) return
      shown.add(k)
      popOne(r)
    })
  } catch (e) {
    // 接口未上线 / 网络异常一律静默：提醒是后台能力，不许打断用户主流程
  } finally {
    inFlight = false
  }
}

onMounted(() => {
  check()
  timer = setInterval(check, POLL_MS)
})

onUnmounted(() => {
  closed = true
  if (timer) clearInterval(timer)
  timer = null
})
</script>

<style scoped>
.reminder-watcher {
  display: none;
}
</style>
