<template>
  <div class="layout">
    <header class="header">
      <div class="brand" @click="go('/notices')">
        <span class="brand-mark">值</span>
        <span class="brand-text">值班通知系统</span>
      </div>
      <nav class="nav">
        <a
          v-for="item in menus"
          :key="item.path"
          :class="['nav-link', { active: activeMenu === item.path }]"
          @click="go(item.path)"
          >{{ item.label }}</a
        >
      </nav>
      <div class="user">
        <span class="name">{{ auth.displayName }}</span>
        <span class="role">{{ auth.roleText }}</span>
        <span v-if="auth.orgName" class="org">{{ auth.orgName }}</span>
        <span class="divider"></span>
        <a class="logout" @click="onLogout">退出</a>
      </div>
    </header>
    <main class="main">
      <slot />
    </main>
    <!-- 到点提醒（进入页面查一次 + 每 60 秒一次），挂在这里对全站生效 -->
    <ReminderWatcher />
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '../stores/auth.js'
import ReminderWatcher from './ReminderWatcher.vue'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()

const menus = computed(() => {
  // 访客（GUEST）的导航按其归属单位（中心 / 部门 / 技术组）显示，
  // 与对应角色完全一致 —— 唯一差别是页面内所有写操作被隐藏。
  const campView = auth.isCamp || auth.isVisitorCamp
  const unitView = auth.isUnit || auth.isVisitorUnit
  const techView = auth.isTechView

  const base = [{ path: '/notices', label: '通知' }]
  // 「通知态势」仅访客可见，紧跟在「通知」之后
  if (auth.isVisitor) base.push({ path: '/notice-dashboard', label: '通知态势' })
  // 「事项记录」对所有登录账号显示（原来只有中心与访客）
  if (auth.isLoggedIn) base.push({ path: '/item-records', label: '事项记录' })
  // 第 25.1 / 31.4 / 33.3 节：周工作安排对中心、分队、技术组与全部访客可见
  if (campView || unitView || auth.isVisitorTech) base.push({ path: '/weekly-plan', label: '周工作安排' })
  // 「会议统计」已下线，技术组只剩参会任务统计表
  if (techView) base.push({ path: '/attend-stats', label: '参会任务统计表' })
  // 公差勤务统计是共享表，所有账号可见
  if (auth.isLoggedIn) base.push({ path: '/duty-stats', label: '公差勤务' })
  // 人员管理紧接「公差勤务」，ADMIN/HQ/DEPT 与访客均可见（访客只读）
  if (auth.isLoggedIn) base.push({ path: '/personnel', label: '人员管理' })
  // 「近期事项」紧跟「人员管理」；中心/部门/技术组与领导（只读）可见，管理员不使用
  if (auth.isLoggedIn && !auth.isAdmin) base.push({ path: '/recent-items', label: '近期事项' })
  if (auth.isAdmin) {
    base.push({ path: '/admin/users', label: '账号管理' })
    // 契约 17.1：「AI 配置」不再单列，已并入「系统维护」页的 Tab
    base.push({ path: '/admin/system', label: '系统维护' })
  }
  return base
})

const activeMenu = computed(() => {
  const p = route.path
  const hit = menus.value.find((m) => p === m.path || p.startsWith(m.path + '/'))
  return hit ? hit.path : p
})

function go(path) {
  if (route.path !== path) router.push(path)
}

function onLogout() {
  auth.logout()
  router.replace('/login')
}
</script>

<style scoped>
.layout {
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  background: var(--page-bg);
}

/* 顶部导航：深蓝主色 + 白字；左右 24px 与内容区 .page-wrap 对齐，避免"导航满宽、内容居中"的割裂感 */
.header {
  display: flex;
  align-items: center;
  gap: 22px;
  padding: 0 24px;
  height: 64px;
  background: var(--brand);
  color: #fff;
  box-shadow: 0 2px 8px rgba(31, 78, 121, 0.18);
  position: sticky;
  top: 0;
  z-index: 20;
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  cursor: pointer;
  white-space: nowrap;
}

.brand-mark {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.16);
  border: 1px solid rgba(255, 255, 255, 0.28);
  font-size: 18px;
  font-weight: 700;
  line-height: 1;
}

.brand-text {
  font-size: 20px;
  font-weight: 700;
  letter-spacing: 0.5px;
  color: #fff;
}

.nav {
  display: flex;
  align-items: center;
  gap: 4px;
  flex: 1;
  min-width: 0;
}

.nav-link {
  padding: 8px 16px;
  border-radius: 8px;
  font-size: 19px;
  font-weight: 500;
  color: rgba(255, 255, 255, 0.82);
  cursor: pointer;
  white-space: nowrap;
  transition: background 0.15s ease, color 0.15s ease;
}

.nav-link:hover {
  background: rgba(255, 255, 255, 0.12);
  color: #fff;
}

/* 当前项高亮：白色半透明底 + 白字加粗 */
.nav-link.active {
  background: rgba(255, 255, 255, 0.2);
  color: #fff;
  font-weight: 700;
  box-shadow: inset 0 -2px 0 0 #ffffff;
}

.user {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 19px;
  color: #fff;
  white-space: nowrap;
}

.user .name {
  font-weight: 700;
}

.user .role {
  font-size: 16px;
  padding: 1px 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.18);
  border: 1px solid rgba(255, 255, 255, 0.3);
  color: #fff;
}

.user .org {
  font-size: 16px;
  color: rgba(255, 255, 255, 0.82);
}

.user .divider {
  width: 1px;
  height: 18px;
  background: rgba(255, 255, 255, 0.32);
}

.user .logout {
  font-size: 19px;
  color: #fff;
  cursor: pointer;
  padding: 6px 12px;
  border-radius: 8px;
  border: 1px solid rgba(255, 255, 255, 0.4);
}

.user .logout:hover {
  background: rgba(255, 255, 255, 0.16);
}

.main {
  flex: 1;
  width: 100%;
}
</style>
