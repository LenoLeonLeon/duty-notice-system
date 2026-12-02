package com.example.duty.controller;

import com.example.duty.common.ApiResult;
import com.example.duty.common.AuthContext;
import com.example.duty.service.DutyStatService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 公差勤务统计（增补 v2 §25.3）：共享表，所有账号可见全部，改/删仅限本人录入的那一行。
 */
@RestController
@RequestMapping("/api/duty-stats")
public class DutyStatController {

    private final DutyStatService service;

    public DutyStatController(DutyStatService service) {
        this.service = service;
    }

    @GetMapping
    public Map<String, Object> list(@RequestParam(required = false) String keyword,
                                    @RequestParam(required = false) String unit,
                                    @RequestParam(required = false) String dutyType,
                                    @RequestParam(defaultValue = "id") String sort,
                                    @RequestParam(defaultValue = "desc") String order) {
        return ApiResult.ok(service.list(keyword, unit, dutyType, sort, order));
    }

    /** 选择项（单位 / 类型），前端下拉框直接用。 */
    @GetMapping("/options")
    public Map<String, Object> options() {
        AuthContext.require();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("units", DutyStatService.unitOptions());
        data.put("dutyTypes", DutyStatService.dutyTypeOptions());
        return ApiResult.ok(data);
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody(required = false) Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.require();
        return ApiResult.ok(service.create(body, u));
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable Long id,
                                      @RequestBody(required = false) Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.require();
        return ApiResult.ok(service.update(id, body, u));
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable Long id) {
        AuthContext.CurrentUser u = AuthContext.require();
        return ApiResult.ok(service.delete(id, u));
    }
}
