package com.example.duty.controller;

import com.example.duty.common.ApiResult;
import com.example.duty.common.AuthContext;
import com.example.duty.service.NoticeDashboardService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 通知态势接口。
 *
 * <p>与 {@link NoticeController} 共用 {@code /api/notices} 前缀，但端点独立：
 * 列表/详情/写操作一行不改（明确不扩散改动）。
 * <p>仅 {@code GUEST} 可用，其它角色 403「通知态势仅访客可用」；纯读，无副作用。
 */
@RestController
@RequestMapping("/api/notices")
public class NoticeDashboardController {

    private final NoticeDashboardService dashboardService;

    public NoticeDashboardController(NoticeDashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    /** GET /api/notices/dashboard：聚合结构固定，字段名/层级不可改。 */
    @GetMapping("/dashboard")
    public Map<String, Object> dashboard() {
        AuthContext.CurrentUser u = AuthContext.require();
        return ApiResult.ok(dashboardService.dashboard(u));
    }
}
