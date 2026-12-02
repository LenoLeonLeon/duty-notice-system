<template>
  <AppLayout>
    <div class="page-wrap">
      <el-card shadow="never" class="card">
        <div class="bar">
          <span class="page-title">会议统计</span>
          <span class="muted">技术组专属</span>
        </div>

        <!-- 契约 17.3：本轮只做骨架，不预设表格列、不调接口、不造假数据 -->
        <el-empty description="功能建设中，具体内容待定" class="empty">
          <template #description>
            <div class="empty-desc">
              <div class="empty-title">功能建设中，具体内容待定</div>
              <div class="empty-hint">具体字段与展示形式待确认后再实现，当前页面仅占位。</div>
            </div>
          </template>
        </el-empty>
      </el-card>
    </div>
  </AppLayout>
</template>

<script setup>
import AppLayout from '../components/AppLayout.vue'

// 增补 v2 第 17.2 / 17.3 节：技术组账号（DEPT 且组织名含「技术组」）专属模块的路由占位页。
// 路由守卫（router/index.js）负责权限：非技术组账号访问会被弹回 /notices。
</script>

<style scoped>
.bar {
  display: flex;
  align-items: baseline;
  gap: 14px;
  flex-wrap: wrap;
}

.empty {
  padding: 40px 0 24px;
}

.empty-desc {
  text-align: center;
}

.empty-title {
  font-size: 19px;
  font-weight: 700;
  color: #1f2329;
  line-height: 1.7;
}

.empty-hint {
  font-size: 16px;
  color: #7a8290;
  line-height: 1.7;
  margin-top: 6px;
}
</style>
