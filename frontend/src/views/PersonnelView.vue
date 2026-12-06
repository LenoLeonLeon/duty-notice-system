<template>
  <AppLayout>
    <div class="page-wrap personnel-page">
      <div class="page-head">
        <div class="head-left">
          <span class="page-title">人员管理</span>
          <span class="muted">
            人员信息由中心/管理员维护全部单位，分队/技术组只能维护本单位人员；人员在位状态由两个部门与技术组各自填报，中心实时可见
            <template v-if="isVisitor">；当前账号为领导，全部只读</template>
          </span>
        </div>
      </div>

      <el-tabs v-model="activeTab" class="personnel-tabs" data-testid="personnel-tabs">
        <el-tab-pane label="人员信息" name="info">
          <PersonInfoTable v-if="loaded.info" />
        </el-tab-pane>
        <el-tab-pane label="人员在位状态" name="status">
          <!-- 懒挂载：切到该 Tab 才请求接口，避免一次性打两个未就绪的接口 -->
          <PersonStatusTable v-if="loaded.status" />
        </el-tab-pane>
      </el-tabs>
    </div>
  </AppLayout>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppLayout from '../components/AppLayout.vue'
import PersonInfoTable from '../components/personnel/PersonInfoTable.vue'
import PersonStatusTable from '../components/personnel/PersonStatusTable.vue'
import { useAuthStore } from '../stores/auth.js'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()

/** 访客只读（页内所有写按钮已隐藏，这里只用于顶部说明文案） */
const isVisitor = computed(() => auth.isVisitor)

const TAB_NAMES = ['info', 'status']
const activeTab = ref(TAB_NAMES.includes(route.query.tab) ? route.query.tab : 'info')

/** 懒挂载标记：一旦挂过就保留，切回时不重新请求 */
const loaded = ref({ info: activeTab.value === 'info', status: activeTab.value === 'status' })

watch(activeTab, (tab) => {
  loaded.value = { ...loaded.value, [tab]: true }
  router.replace({ query: { ...route.query, tab } })
})
</script>

<style scoped>
.page-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
  margin-bottom: 4px;
}

.head-left {
  display: flex;
  align-items: baseline;
  gap: 14px;
  flex-wrap: wrap;
}

.personnel-tabs {
  margin-top: 6px;
}

.personnel-tabs :deep(.el-tabs__item) {
  font-size: 20px;
  font-weight: 600;
  height: 48px;
  line-height: 48px;
}

.personnel-tabs :deep(.el-tabs__header) {
  margin-bottom: 14px;
}
</style>
