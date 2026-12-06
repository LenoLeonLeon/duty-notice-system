package com.example.duty.controller;

import com.example.duty.common.ApiResult;
import com.example.duty.common.Json;
import com.example.duty.service.WeekPlanService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 周工作安排：周维度的 5 个接口。
 * <p>权限在 {@link WeekPlanService} 内统一判定：HQ 与 DEPT 可用，ADMIN 一律 403。
 */
@RestController
@RequestMapping("/api/week-plans")
public class WeekPlanController {

    private final WeekPlanService service;

    public WeekPlanController(WeekPlanService service) {
        this.service = service;
    }

    @GetMapping
    public Map<String, Object> list() {
        return ApiResult.ok(service.list());
    }

    @GetMapping("/{id}")
    public Map<String, Object> detail(@PathVariable Long id) {
        return ApiResult.ok(service.detail(id));
    }

    /** body {weekStart}：新建一周，weekEnd = weekStart + 6 天。 */
    @PostMapping
    public Map<String, Object> create(@RequestBody(required = false) Map<String, Object> body) {
        return ApiResult.ok(service.create(body));
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable Long id) {
        return ApiResult.ok(service.delete(id));
    }

    /** body {remark}：只改整周备注，空串=清空。 */
    @PutMapping("/{id}/remark")
    public Map<String, Object> updateRemark(@PathVariable Long id,
                                            @RequestBody(required = false) Map<String, Object> body) {
        return ApiResult.ok(service.updateRemark(id, body));
    }

    /** body {workDate, period, content, person}：加一行。 */
    @PostMapping("/{id}/items")
    public Map<String, Object> addItem(@PathVariable Long id,
                                       @RequestBody(required = false) Map<String, Object> body) {
        return ApiResult.ok(service.addItem(id, body));
    }

    /** 按模板生成：把本单位模板套到该周 → {inserted, skipped, weekId}。 */
    @PostMapping("/{id}/apply-template")
    public Map<String, Object> applyTemplate(@PathVariable Long id) {
        return ApiResult.ok(service.applyTemplate(id));
    }

    /**
     * 导出 .xlsx：文件名 {@code <weekTitle><单位名>周工作安排.xlsx}。
     * <p>中文名只走 {@code filename*=UTF-8''}（RFC 6266），filename= 保持纯 ASCII，
     * 否则 Tomcat 会把整条 Content-Disposition 头丢掉。
     */
    @GetMapping("/{id}/export")
    public void export(@PathVariable Long id, HttpServletResponse resp) throws IOException {
        writeXlsx(service.export(id), "week-plan.xlsx", resp);
    }

    /** 导出选中的表（-1）：body {@code {"ids":[1,2,3]}} → 一个 xlsx，每周一个 sheet。 */
    @PostMapping("/export")
    public void exportSelected(@RequestBody(required = false) Map<String, Object> body,
                               HttpServletResponse resp) throws IOException {
        WeekPlanService.ExportFile file = service.exportSelected(Json.longs(body, "ids"));
        writeXlsx(file, "week-plans.xlsx", resp);
    }

    /** 导出所有表（-2）：当前账号全部周。 */
    @GetMapping("/export-all")
    public void exportAll(HttpServletResponse resp) throws IOException {
        writeXlsx(service.exportAll(), "week-plans-all.xlsx", resp);
    }

    /** 按日期范围导出（-3）：与 [from,to] 有交集的周。 */
    @GetMapping("/export-range")
    public void exportRange(@RequestParam(value = "from", required = false) String from,
                            @RequestParam(value = "to", required = false) String to,
                            HttpServletResponse resp) throws IOException {
        WeekPlanService.ExportFile file = service.exportRange(from, to);
        writeXlsx(file, "week-plans-range.xlsx", resp);
    }

    /** 统一的 xlsx 下发：中文名只走 {@code filename*=UTF-8''}，filename= 保持纯 ASCII。 */
    private static void writeXlsx(WeekPlanService.ExportFile file, String asciiName,
                                  HttpServletResponse resp) throws IOException {
        String encoded = URLEncoder.encode(file.fileName(), StandardCharsets.UTF_8).replace("+", "%20");
        resp.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        resp.setHeader("Content-Disposition",
                "attachment; filename=\"" + asciiName + "\"; filename*=UTF-8''" + encoded);
        resp.setHeader("Cache-Control", "no-store");
        resp.setContentLength(file.bytes().length);
        resp.getOutputStream().write(file.bytes());
        resp.flushBuffer();
    }

    /**
     * 周工作安排模板：路径前缀是 {@code /api/week-plan-templates}，
     * 与 {@code /api/week-plans} 不同，所以单独成一个 handler。
     * <p>写成静态嵌套类是因为本次改动只允许动这个文件（不新增 controller 文件）；
     * Spring 组件扫描对 static 嵌套类同样按独立 bean 注册，映射与普通 controller 无异。
     * <p>权限一律走 {@link WeekPlanService}：{@code requireTechRoom()} + 单位取自登录态。
     */
    @RestController
    @RequestMapping("/api/week-plan-templates")
    public static class TemplateController {

        private final WeekPlanService service;

        public TemplateController(WeekPlanService service) {
            this.service = service;
        }

        /** 本单位模板；没有就自动建空的（幂等）。 */
        @GetMapping("/mine")
        public Map<String, Object> mine() {
            return ApiResult.ok(service.template());
        }

        /** body {weekday, period, content, person?} → 新增一条，返回该条。 */
        @PostMapping("/items")
        public Map<String, Object> addItem(@RequestBody(required = false) Map<String, Object> body) {
            return ApiResult.ok(service.addTemplateItem(body));
        }

        /** body 同上 → 改一条，返回该条。 */
        @PutMapping("/items/{id}")
        public Map<String, Object> updateItem(@PathVariable Long id,
                                              @RequestBody(required = false) Map<String, Object> body) {
            return ApiResult.ok(service.updateTemplateItem(id, body));
        }

        /** 删一条，返回删除后的模板。 */
        @DeleteMapping("/items/{id}")
        public Map<String, Object> deleteItem(@PathVariable Long id) {
            return ApiResult.ok(service.deleteTemplateItem(id));
        }
    }
}
