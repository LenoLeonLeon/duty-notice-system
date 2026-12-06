import { createRouter, createWebHashHistory } from 'vue-router'
import { useAuthStore } from '../stores/auth.js'

// 说明：使用 hash 模式（URL 形如 /#/notices），这样后端把 dist 放进 static 目录后，
// 直接刷新深层页面也不会 404，无需后端额外加 SPA fallback。
// 若后端已配置 index.html 回退，可把 createWebHashHistory 换成 createWebHistory（见 README）。
const routes = [
  { path: '/', redirect: '/notices' },
  { path: '/login', name: 'login', component: () => import('../views/LoginView.vue'), meta: { public: true } },
  {
    path: '/notices',
    name: 'notices',
    component: () => import('../views/NoticeListView.vue'),
    meta: { title: '通知列表' }
  },
  {
    // 第 35.1 / 35.3 节：事项记录对所有登录账号开放（ADMIN/HQ/DEPT 可写，GUEST 只读）。
    // 不再用 roles 限制；页面内部按角色隐藏写操作。
    path: '/item-records',
    name: 'item-records',
    component: () => import('../views/ItemRecordView.vue'),
    meta: { title: '事项记录' }
  },
  {
    path: '/notices/new',
    name: 'notice-new',
    component: () => import('../views/NoticeFormView.vue'),
    // 分队/技术组也能录入（保存为 PRIVATE，仅录入人可见）
    meta: { title: '录入通知', roles: ['ADMIN', 'HQ', 'DEPT'] }
  },
  {
    path: '/notices/:id',
    name: 'notice-detail',
    component: () => import('../views/NoticeDetailView.vue'),
    meta: { title: '通知详情' }
  },
  {
    path: '/notices/:id/edit',
    name: 'notice-edit',
    component: () => import('../views/NoticeFormView.vue'),
    meta: { title: '编辑通知', roles: ['ADMIN', 'HQ', 'DEPT'] }
  },
  {
    // 通知态势（访客专属 · 图表化 · 可下钻）。
    // 只有 GUEST 可达；ADMIN/HQ/DEPT 直访由守卫送回 /notices，后端接口同样只放行 GUEST（403）。
    path: '/notice-dashboard',
    name: 'notice-dashboard',
    component: () => import('../views/NoticeDashboardView.vue'),
    meta: { title: '通知态势', roles: ['GUEST'] }
  },
  {
    // 从「仅技术组」放开为 HQ 与 DEPT（中心/一部/二部/技术组）都能用；
    // 每个账号只看自己那一份（后端 owner_user_id 隔离）。
    // 访客（GUEST）同样可见。
    path: '/weekly-plan',
    name: 'weekly-plan',
    component: () => import('../views/WeeklyPlanView.vue'),
    meta: { title: '周工作安排', roles: ['HQ', 'DEPT', 'GUEST'] }
  },
  {
    // 共享表，所有账号可见（改/删仅限自己那一行）
    path: '/duty-stats',
    name: 'duty-stats',
    component: () => import('../views/DutyStatsView.vue'),
    meta: { title: '公差勤务' }
  },
  {
    // 人员管理（与通知、公差勤务同级），紧接「公差勤务」之后。
    // 可见：ADMIN / HQ / DEPT 以及访客（GUEST 只读，页内写按钮由页面按角色隐藏）。
    path: '/personnel',
    name: 'personnel',
    component: () => import('../views/PersonnelView.vue'),
    meta: { title: '人员管理', roles: ['ADMIN', 'HQ', 'DEPT', 'GUEST'] }
  },
  {
    // 近期事项（应对抽查的条目梳理），紧接「人员管理」之后。
    // 管理员不使用该模块（后端同样 403），领导只读。
    path: '/recent-items',
    name: 'recent-items',
    component: () => import('../views/RecentItemsView.vue'),
    meta: { title: '近期事项', roles: ['HQ', 'DEPT', 'GUEST'] }
  },
  // 「值班排班表」已删除（导航项、路由、页面、接口全删），
  // 直访该路径由末尾的 catch-all 落到 #/notices。
  // 技术组「会议统计」已下线，导航项与路由一并移除。
  // 页面文件保留（不再可达、不再打包），直访 #/meeting-stats 由末尾的 catch-all 落到 #/notices。
  {
    // 参会任务统计表，只有「DEPT + 组织名含技术组」能用；
    // 归属技术组的访客导航与技术组一致，同样可达（页面内只读）。
    // 其它账号直访会被守卫弹回 /notices（techRoomOnly 复用 17.2 的判定与 orgName 补齐逻辑）。
    path: '/attend-stats',
    name: 'attend-stats',
    component: () => import('../views/AttendStatsView.vue'),
    meta: { title: '参会任务统计表', roles: ['DEPT', 'GUEST'], techRoomOnly: true }
  },
  {
    // 回收站，仅 HQ/ADMIN。分队直接访问会被守卫弹回 /notices
    path: '/recycle',
    name: 'recycle',
    component: () => import('../views/RecycleView.vue'),
    meta: { title: '回收站', roles: ['HQ', 'ADMIN'] }
  },
  {
    path: '/admin/users',
    name: 'admin-users',
    component: () => import('../views/AdminUsersView.vue'),
    meta: { title: '账号管理', roles: ['ADMIN'] }
  },
  {
    // AI 配置已并入「系统维护」页的 Tab，旧链接重定向到 AI 分区，避免 404
    path: '/admin/ai',
    name: 'admin-ai',
    redirect: () => ({ path: '/admin/system', query: { tab: 'ai' } })
  },
  {
    path: '/admin/system',
    name: 'admin-system',
    component: () => import('../views/AdminSystemView.vue'),
    meta: { title: '系统维护', roles: ['ADMIN'] }
  },
  { path: '/:pathMatch(.*)*', redirect: '/notices' }
]

const router = createRouter({
  history: createWebHashHistory(),
  routes
})

router.beforeEach(async (to) => {
  const auth = useAuthStore()
  if (to.meta?.public) {
    return true
  }
  if (!auth.isLoggedIn) {
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  // /admin/* 仅 ADMIN
  const roles = to.meta?.roles
  if (roles && !roles.includes(auth.role)) {
    return { path: '/notices' }
  }
  // 技术组专属模块：不是「DEPT + 组织名含技术组」、
  // 也不是「归属技术组的访客」一律弹回通知列表。
  // 老会话缓存可能缺 orgName，此时先向 /api/auth/me 补齐再判定。
  if (to.meta?.techRoomOnly) {
    if (!auth.isTechView) await auth.ensureOrgName()
    if (!auth.isTechView) return { path: '/notices' }
  }
  return true
})

export default router
