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
        <!-- 深浅色切换 -->
        <button
          type="button"
          class="theme-toggle"
          :title="isDark ? '切换为浅色模式' : '切换为深色模式'"
          data-testid="theme-toggle"
          @click="onToggleTheme"
        >
          <span class="theme-icon">{{ isDark ? '☀' : '☾' }}</span>
        </button>
        <span class="name">{{ auth.displayName }}</span>
        <span class="role">{{ auth.roleText }}</span>
        <span v-if="auth.orgName" class="org">{{ auth.orgName }}</span>
        <span class="divider"></span>
        <a class="logout" @click="onLogout">退出</a>
      </div>
    </header>
    <main class="main">
      <!--：断网时的统一提示：说明当前是只读快照，避免误以为数据是实时的 -->
      <div v-if="!offline.online || offline.servedFromSnapshot" class="offline-bar" data-testid="offline-bar">
        <template v-if="offline.enabled">
          <b>当前离线（只读）</b>
          <span class="ob-sub">正在显示 {{ offline.snapshotStamp || offline.savedAt }} 下载到本机的快照（只读）；联网后刷新即恢复实时数据。</span>
        </template>
        <template v-else>
          <b>当前离线</b>
          <span class="ob-sub">本机没有离线数据，请联网后到「通知」页点「离线可用」下载一次。</span>
        </template>
      </div>
      <slot />
    </main>
    <!-- 回到顶部：全站常驻右下角，位置在「+ 录入通知」悬浮钮（bottom 32px / 高 56px）正上方 -->
    <button
      type="button"
      class="fab-top"
      title="回到页面最上面"
      aria-label="回到顶部"
      data-testid="fab-back-top"
      @click="scrollToTop"
    >
      <span class="fab-top-icon">↑</span>
      <span class="fab-top-text">顶部</span>
    </button>
    <!-- 到点提醒（进入页面查一次 + 每 60 秒一次），挂在这里对全站生效 -->
    <ReminderWatcher />
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '../stores/auth.js'
import ReminderWatcher from './ReminderWatcher.vue'
import { useOfflineStore } from '../stores/offline.js'
import { getTheme, toggleTheme } from '../utils/theme.js'

const auth = useAuthStore()
/**：离线状态（断网提示 + 是否已下载过快照） */
const offline = useOfflineStore()

/**：深浅色模式（切换后写 localStorage，刷新保持） */
const isDark = ref(getTheme() === 'dark')
function onToggleTheme() {
  const next = toggleTheme()
  isDark.value = next === 'dark'
}

/**：回到页面最上面（滚动容器是 window，与列表页 scrollToTop 一致） */
function scrollToTop() {
  window.scrollTo({ top: 0, behavior: 'smooth' })
}
onMounted(() => {
  offline.hydrate()
})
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

/* 离线提示条：断网时常驻顶部，颜色偏暖，避免与正常页面混淆 */
/* 回到顶部：右下角常驻，压在「+ 录入通知」(bottom 32px, 高 56px) 上方 */
/* 深浅色切换按钮：与导航同色系，不抢视线 */
.theme-toggle {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  padding: 0;
  border-radius: 50%;
  border: 1px solid rgba(255, 255, 255, 0.45);
  background: transparent;
  color: #fff;
  font-family: inherit;
  font-size: 19px;
  line-height: 1;
  cursor: pointer;
  transition: background-color 0.15s ease;
}

.theme-toggle:hover {
  background: rgba(255, 255, 255, 0.16);
}

.fab-top {
  position: fixed;
  right: 32px;
  bottom: 100px;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 40px;
  padding: 0 14px;
  font-family: inherit;
  font-size: 16px;
  font-weight: 600;
  color: var(--brand, #1f4e79);
  background: #fff;
  border: 1px solid #cfdbe8;
  border-radius: 999px;
  box-shadow: 0 4px 14px rgba(15, 40, 64, 0.18);
  cursor: pointer;
  z-index: 29;
  transition: background-color 0.16s ease, box-shadow 0.16s ease, transform 0.16s ease;
}

.fab-top:hover {
  background: #eef4fa;
  box-shadow: 0 6px 18px rgba(15, 40, 64, 0.24);
  transform: translateY(-1px);
}

.fab-top:active {
  transform: translateY(0);
}

.fab-top-icon {
  font-size: 18px;
  line-height: 1;
}

/* 窄屏只留图标，避免和「+ 录入通知」挤在一起 */
@media (max-width: 900px) {
  .fab-top-text {
    display: none;
  }
  .fab-top {
    padding: 0 12px;
  }
}

.offline-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin: 10px 16px 0;
  padding: 10px 14px;
  border: 1px solid #f0d9a8;
  border-left: 4px solid #d99000;
  border-radius: 8px;
  background: #fff8e8;
  color: #8a5a00;
  font-size: 17px;
}

.offline-bar .ob-sub {
  color: #9a7220;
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
