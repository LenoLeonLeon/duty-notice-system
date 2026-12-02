package com.example.duty.controller;

import com.example.duty.common.ApiResult;
import com.example.duty.common.AuthContext;
import com.example.duty.service.RoutineTaskService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 经常性工作（增补 v2 §32.3）。
 *
 * <p>建改删仅中心/管理员（{@link AuthContext#requireCamp()} 把 ADMIN 也算中心）；
 * 部门/技术组只读本单位并能点「已完成」；访客只读 —— 一切写接口对 DEPT/GUEST 都是 403。
 */
@RestController
@RequestMapping("/api/routine-tasks")
public class RoutineTaskController {

    private final RoutineTaskService service;

    public RoutineTaskController(RoutineTaskService service) {
        this.service = service;
    }

    /**
     * tab=all|due|done；不传=all。enabled=1|0|all；不传=1（增补 v2 §49.4）。
     * <p>增补 v2 §34.4：新增 {@code page}/{@code size}（默认 1/50，size 上限 200）；
     * 不传分页参数时返回第一页 50 条 + total，老前端照旧可用。
     */
    @GetMapping
    public Map<String, Object> list(@RequestParam(defaultValue = "all") String tab,
                                    @RequestParam(defaultValue = "1") int page,
                                    @RequestParam(defaultValue = "50") int size,
                                    @RequestParam(required = false) String enabled) {
        return ApiResult.ok(service.list(tab, page, size, enabled, AuthContext.require()));
    }

    @GetMapping("/{id}")
    public Map<String, Object> detail(@PathVariable Long id) {
        return ApiResult.ok(service.detail(id, AuthContext.require()));
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody(required = false) Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.requireCamp();
        return ApiResult.ok(service.create(body, u));
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable Long id,
                                      @RequestBody(required = false) Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.requireCamp();
        return ApiResult.ok(service.update(id, body, u));
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable Long id) {
        AuthContext.CurrentUser u = AuthContext.requireCamp();
        return ApiResult.ok(service.delete(id, u));
    }

    /**
     * 「已完成」= 完成本周期（增补 v2 §49.1）：完成后事项保留、提示消失、
     * 自动指向下一周期；{@code done} 列保持 0。停用的事项返回业务码 409。
     */
    @PostMapping("/{id}/done")
    public Map<String, Object> done(@PathVariable Long id) {
        AuthContext.CurrentUser u = AuthContext.require();
        return ApiResult.ok(service.done(id, u));
    }

    /** 停用（增补 v2 §49.4）：仅中心/管理员。停用后不再提示，仍可物理删除。 */
    @PostMapping("/{id}/disable")
    public Map<String, Object> disable(@PathVariable Long id) {
        AuthContext.CurrentUser u = AuthContext.requireCamp();
        return ApiResult.ok(service.setEnabled(id, false, u));
    }

    /** 启用（增补 v2 §49.4）：仅中心/管理员。 */
    @PostMapping("/{id}/enable")
    public Map<String, Object> enable(@PathVariable Long id) {
        AuthContext.CurrentUser u = AuthContext.requireCamp();
        return ApiResult.ok(service.setEnabled(id, true, u));
    }

    /** 最近完成记录（增补 v2 §49.3）：默认 5 条，最多 50。 */
    @GetMapping("/{id}/logs")
    public Map<String, Object> logs(@PathVariable Long id,
                                    @RequestParam(required = false) Integer limit) {
        return ApiResult.ok(service.logs(id, limit, AuthContext.require()));
    }
}
