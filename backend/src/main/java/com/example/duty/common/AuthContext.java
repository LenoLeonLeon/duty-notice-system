package com.example.duty.common;

/**
 * 当前登录人（一次请求一个线程内有效）。
 */
public final class AuthContext {

    /** 访客写操作被拒时的统一文案（增补 v2 §33.2）。 */
    public static final String GUEST_READONLY = "访客账号为只读，仅可使用记事本";

    /** ADMIN / HQ / DEPT / GUEST */
    public record CurrentUser(Long userId, String username, String role, Long orgId) {

        public boolean isAdmin() {
            return "ADMIN".equals(role);
        }

        /** 中心（含管理员）：可见全部、可录入/编辑/完成 */
        public boolean isHq() {
            return "HQ".equals(role) || "ADMIN".equals(role);
        }

        public boolean isUnit() {
            return "DEPT".equals(role);
        }

        /**
         * 访客（增补 v2 §33）：可见范围由 org_id 推导（见 {@link ScopeService}），且**一律只读** ——
         * 录入/编辑/删除/完成/撤回/提醒/批量/回收站/备注/置顶/提醒设置，以及事项记录、周工作安排、
         * 参会与公差勤务的写，全部 403；唯一例外是记事本（GET/PUT /api/notepad）。
         */
        public boolean isVisitor() {
            return "GUEST".equals(role);
        }
    }

    private static final ThreadLocal<CurrentUser> HOLDER = new ThreadLocal<>();

    private AuthContext() {
    }

    public static void set(CurrentUser user) {
        HOLDER.set(user);
    }

    public static CurrentUser get() {
        return HOLDER.get();
    }

    /** 取当前用户，未登录直接 401。 */
    public static CurrentUser require() {
        CurrentUser u = HOLDER.get();
        if (u == null) {
            throw new BizException(BizException.UNAUTHORIZED, "未登录或登录已过期");
        }
        return u;
    }

    /** 要求中心/管理员权限。 */
    public static CurrentUser requireCamp() {
        CurrentUser u = require();
        if (!u.isHq()) {
            throw new BizException(BizException.FORBIDDEN, "仅中心/管理员可执行该操作");
        }
        return u;
    }

    /** 要求部门权限。 */
    public static CurrentUser requireUnit() {
        CurrentUser u = require();
        if (!u.isUnit()) {
            throw new BizException(BizException.FORBIDDEN, "仅部门可执行该操作");
        }
        return u;
    }

    /**
     * 要求写权限（增补 v2 §33.2）：访客一律 403，唯一放行的是记事本
     * （记事本走 {@code NotepadController}，不经过这里）。
     */
    public static CurrentUser requireWritable() {
        CurrentUser u = require();
        if (u.isVisitor()) {
            throw new BizException(BizException.FORBIDDEN, GUEST_READONLY);
        }
        return u;
    }

    /** 要求管理员权限。 */
    public static CurrentUser requireAdmin() {
        CurrentUser u = require();
        if (!u.isAdmin()) {
            throw new BizException(BizException.FORBIDDEN, "仅管理员可执行该操作");
        }
        return u;
    }

    public static void clear() {
        HOLDER.remove();
    }
}
