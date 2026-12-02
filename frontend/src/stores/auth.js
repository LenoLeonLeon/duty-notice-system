import { defineStore } from 'pinia'
import { authApi } from '../api/index.js'
import { TOKEN_KEY, USER_KEY } from '../api/http.js'

function readUser() {
  try {
    const raw = localStorage.getItem(USER_KEY)
    return raw ? JSON.parse(raw) : null
  } catch (e) {
    return null
  }
}

/** 组织名判定：技术组按名字（组织可增删改名，硬编码 id 会失效，沿用 17.2 的口径） */
function isTechOrgName(user) {
  return !!user && String(user.orgName || '').includes('技术组')
}

/**
 * 增补 v2 第 33.1 节：访客归属等级 HQ / DEPT / TECH。
 * 由 sys_user.org_id 对应的组织名推导 —— 中心级＝与中心一致，部门级＝与连一致，技术组＝与技术组一致；
 * 角色仍是 GUEST，不新增角色枚举。
 */
export function visitorLevelOf(user) {
  if (!user || user.role !== 'GUEST') return null
  if (isTechOrgName(user)) return 'TECH'
  if (String(user.orgName || '').includes('连')) return 'DEPT'
  return 'HQ'
}

export const useAuthStore = defineStore('auth', {
  state: () => ({
    token: localStorage.getItem(TOKEN_KEY) || '',
    user: readUser(),
    /** 防止并发重复请求 /auth/me 补 orgName */
    orgNameFetching: false
  }),
  getters: {
    isLoggedIn: (s) => !!s.token,
    role: (s) => s.user?.role || '',
    isAdmin: (s) => s.user?.role === 'ADMIN',
    /** 录入/编辑/删除通知：ADMIN / HQ */
    canManageNotices: (s) => s.user?.role === 'ADMIN' || s.user?.role === 'HQ',
    isUnit: (s) => s.user?.role === 'DEPT',
    /** 中心级：可见「事项记录」的角色（增补 v2 第 16.1 节） */
    isHq: (s) => s.user?.role === 'HQ',
    /**
     * 访客（增补 v2 第 31.4 节）：只读角色。
     * 可见范围与中心一致（通知/事项记录/周工作安排/公共勤务），但没有任何写权限：
     * 不能录入/编辑/删除/完成/撤回/提醒下级，也进不了账号管理、系统维护、回收站、参会任务统计表。
     */
    isVisitor: (s) => s.user?.role === 'GUEST',
    /**
     * 技术组账号：DEPT 且所属组织名称含「技术组」（增补 v2 第 17.2 节，即 juser）。
     * 按组织名称判断而非组织 id —— 组织可增删改名，硬编码 id 会失效。
     */
    isTechRoom: (s) => s.user?.role === 'DEPT' && isTechOrgName(s.user),
    /**
     * 增补 v2 第 33.3 节：访客按归属单位决定导航与可见模块。
     * visitorLevel = null（非访客）/ 'HQ' / 'DEPT' / 'TECH'
     */
    visitorLevel: (s) => visitorLevelOf(s.user),
    /** 中心级访客：导航与中心一致（通知 / 事项记录 / 周工作安排 / 公共勤务） */
    isVisitorCamp: (s) => s.user?.role === 'GUEST' && visitorLevelOf(s.user) === 'HQ',
    /** 部门级访客：导航与该连一致 */
    isVisitorUnit: (s) => s.user?.role === 'GUEST' && visitorLevelOf(s.user) === 'DEPT',
    /** 技术组访客：导航与技术组一致（含参会任务统计表） */
    isVisitorTech: (s) => s.user?.role === 'GUEST' && visitorLevelOf(s.user) === 'TECH',
    /**
     * 能进「参会任务统计表」：技术组账号（DEPT）与归属技术组的访客。
     * 路由守卫 techRoomOnly 用这一个判定，避免两处口径分叉。
     */
    isTechView: (s) =>
      (s.user?.role === 'DEPT' ? isTechOrgName(s.user) : false) ||
      (s.user?.role === 'GUEST' && visitorLevelOf(s.user) === 'TECH'),
    /**
     * 录入通知（增补 v2 第 25.7 节）：ADMIN / HQ / DEPT 全部可以录入。
     * 部门/技术组录入时后端强制 scope=PRIVATE（仅创建者自己可见），所以前端不需要选接收单位。
     * 增补 v2 第 31.4 节：访客（GUEST）不在其中 —— 后端同样返回 403。
     */
    canCreateNotice: (s) => ['ADMIN', 'HQ', 'DEPT'].includes(s.user?.role),
    /** 部门/技术组账号：录入时隐藏「接收范围」，单位固定为自己（增补 v2 第 25.7 节） */
    isPrivateScopeCreator: (s) => s.user?.role === 'DEPT',
    /**
     * 增补 v2 第 29.4 节：「值班排班表」整项删除，原先的相关判定一并移除。
     */
    orgId: (s) => (s.user?.orgId === undefined ? null : s.user.orgId),
    displayName: (s) => s.user?.displayName || s.user?.username || '',
    orgName: (s) => s.user?.orgName || '',
    roleText: (s) => ({ ADMIN: '管理员', HQ: '中心', DEPT: '部门', GUEST: '访客' }[s.user?.role] || '未知')
  },
  actions: {
    persist() {
      if (this.token) localStorage.setItem(TOKEN_KEY, this.token)
      else localStorage.removeItem(TOKEN_KEY)
      if (this.user) localStorage.setItem(USER_KEY, JSON.stringify(this.user))
      else localStorage.removeItem(USER_KEY)
    },
    setSession(token, user) {
      this.token = token || ''
      this.user = user || null
      this.persist()
    },
    clear() {
      this.token = ''
      this.user = null
      localStorage.removeItem(TOKEN_KEY)
      localStorage.removeItem(USER_KEY)
    },
    async login(username, password) {
      // 契约：{token, user:{id,username,displayName,role,orgId,orgName}}
      const data = await authApi.login(username, password)
      this.setSession(data?.token, data?.user)
      return data?.user
    },
    async fetchMe() {
      const user = await authApi.me()
      this.user = user
      this.persist()
      return user
    },
    /**
     * 补齐 user.orgName（登录返回已含该字段，此处只兜底老会话缓存）。
     * 失败时静默：拿不到组织名就按「非技术组」处理，不阻塞其它路由。
     */
    async ensureOrgName() {
      if (!this.token || !this.user || this.user.orgName) return this.user
      if (this.orgNameFetching) return this.user
      this.orgNameFetching = true
      try {
        const user = await authApi.me()
        if (user) {
          this.user = user
          this.persist()
        }
      } catch (e) {
        /* 忽略：无组织名时不放行技术组路由 */
      } finally {
        this.orgNameFetching = false
      }
      return this.user
    },
    logout() {
      this.clear()
    }
  }
})
