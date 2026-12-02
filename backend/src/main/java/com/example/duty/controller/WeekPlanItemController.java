package com.example.duty.controller;

import com.example.duty.common.ApiResult;
import com.example.duty.service.WeekPlanService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 周工作安排的行（增补 v2 §24.4）：PUT / DELETE。
 * <p>与 /api/week-plans 分开是因为路径段不同（契约要求 week-plan-items）。
 */
@RestController
@RequestMapping("/api/week-plan-items")
public class WeekPlanItemController {

    private final WeekPlanService service;

    public WeekPlanItemController(WeekPlanService service) {
        this.service = service;
    }

    @PutMapping("/{itemId}")
    public Map<String, Object> update(@PathVariable Long itemId,
                                      @RequestBody(required = false) Map<String, Object> body) {
        return ApiResult.ok(service.updateItem(itemId, body));
    }

    @DeleteMapping("/{itemId}")
    public Map<String, Object> delete(@PathVariable Long itemId) {
        return ApiResult.ok(service.deleteItem(itemId));
    }
}
