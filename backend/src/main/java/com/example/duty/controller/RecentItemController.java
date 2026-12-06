package com.example.duty.controller;

import com.example.duty.common.ApiResult;
import com.example.duty.service.RecentItemService;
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
 * 近期事项：中心 / 部门 / 技术组各自梳理的重点事项，用于应对抽查。
 *
 * <p>权限与单位隔离全在 {@link RecentItemService} 内：ADMIN 403、GUEST 只读、
 * 单位一律取登录态，本类不接收任何 orgId / userId 入参。
 */
@RestController
@RequestMapping("/api/recent-items")
public class RecentItemController {

    private final RecentItemService service;

    public RecentItemController(RecentItemService service) {
        this.service = service;
    }

    /** 列表：archived 0 在办（缺省）/ 1 已归档 / all；另可按关键字、分类、落实情况筛。 */
    @GetMapping
    public Map<String, Object> list(@RequestParam(required = false) String archived,
                                    @RequestParam(required = false) String keyword,
                                    @RequestParam(required = false) String category,
                                    @RequestParam(required = false) String progress) {
        return ApiResult.ok(service.list(archived, keyword, category, progress));
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody(required = false) Map<String, Object> body) {
        return ApiResult.ok(service.create(body));
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable Long id,
                                      @RequestBody(required = false) Map<String, Object> body) {
        return ApiResult.ok(service.update(id, body));
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable Long id) {
        service.delete(id);
        return ApiResult.ok();
    }

    /** 归档 / 取消归档：body {archived: true|false} */
    @PostMapping("/{id}/archive")
    public Map<String, Object> archive(@PathVariable Long id,
                                       @RequestBody(required = false) Map<String, Object> body) {
        return ApiResult.ok(service.setArchived(id, body));
    }
}
