<template>
  <AppLayout>
    <div class="page-wrap">
      <AiConfigPanel />
    </div>
  </AppLayout>
</template>

<script setup>
import AppLayout from '../components/AppLayout.vue'
import AiConfigPanel from '../components/AiConfigPanel.vue'

// 增补 v2 第 17.1 节：AI 配置已并入「系统维护」页的 Tab。
// /admin/ai 路由改为重定向到 /admin/system?tab=ai，本视图保留为等价入口包装，
// 表单逻辑本身在 components/AiConfigPanel.vue。
</script>
