package com.example.duty.controller;

import com.example.duty.common.ApiResult;
import com.example.duty.service.PersonStatusService;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 人员管理 · 板块二「人员在位状态」（增补 v2 §37.3 / §37.4，字段与导入按 **§38** 改造）。
 *
 * <p>读：所有账号（含访客，按组织范围）；写：**仅记录所属单位的 DEPT 账号**
 * （一部/二部/技术组各自填本单位，中心/管理员/访客只读、403）。
 */
@RestController
@RequestMapping("/api/person-status")
public class PersonStatusController {

    private static final Logger log = LoggerFactory.getLogger(PersonStatusController.class);

    private static final String XLSX_MIME =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final PersonStatusService service;

    public PersonStatusController(PersonStatusService service) {
        this.service = service;
    }

    /**
     * 筛选：category / typeCode（多值逗号分隔）/ orgId / keyword / from / to / reviewStatus（§38.3、§41.3）
     * + backed（§44.4：0=在队（默认）/ 1=已归队 / all=全部）
     * + phase（§50.1：active=现在有变动（默认）/ upcoming=未到时间 / all=不按相位过滤）。
     */
    @GetMapping
    public Map<String, Object> list(@RequestParam(required = false) Long orgId,
                                    @RequestParam(required = false) String category,
                                    @RequestParam(required = false) String typeCode,
                                    @RequestParam(required = false) String from,
                                    @RequestParam(required = false) String to,
                                    @RequestParam(required = false) String keyword,
                                    @RequestParam(required = false) String reviewStatus,
                                    @RequestParam(required = false) String backed,
                                    @RequestParam(required = false) String phase) {
        return ApiResult.ok(service.list(orgId, category, typeCode, from, to, keyword, reviewStatus, backed, phase));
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

    /** POST /api/person-status/{id}/approve → 审核通过（§41.1，仅中心/管理员） */
    @PostMapping("/{id}/approve")
    public Map<String, Object> approve(@PathVariable Long id) {
        return ApiResult.ok(service.approve(id));
    }

    /** POST /api/person-status/{id}/reject body {note} → 退回 + 退回原因（§41.1，仅中心/管理员） */
    @PostMapping("/{id}/reject")
    public Map<String, Object> reject(@PathVariable Long id,
                                      @RequestBody(required = false) Map<String, Object> body) {
        return ApiResult.ok(service.reject(id, body));
    }

    /** POST /api/person-status/{id}/back → 归队确认（§44.3，本单位 DEPT + 中心/管理员） */
    @PostMapping("/{id}/back")
    public Map<String, Object> back(@PathVariable Long id) {
        return ApiResult.ok(service.back(id));
    }

    /** POST /api/person-status/{id}/unback → 撤销归队确认（§45.1，权限同 back，未归队 409） */
    @PostMapping("/{id}/unback")
    public Map<String, Object> unback(@PathVariable Long id) {
        return ApiResult.ok(service.unback(id));
    }

    /**
     * GET /api/person-status/backed?days=30&orgId= → 最近归队记录（§45.2）。
     * 只读，供前端「最近归队（N）」入口展示 + 逐条撤销。
     */
    @GetMapping("/backed")
    public Map<String, Object> backed(@RequestParam(required = false) Integer days,
                                      @RequestParam(required = false) Long orgId) {
        return ApiResult.ok(service.recentBacked(days, orgId));
    }

    /** GET /api/person-status/yearly?year=&orgId= → 全年状态统计（§45.3，年终总结用） */
    @GetMapping("/yearly")
    public Map<String, Object> yearly(@RequestParam(required = false) Integer year,
                                      @RequestParam(required = false) Long orgId) {
        return ApiResult.ok(service.yearly(year, orgId));
    }

    /** GET /api/person-status/yearly/export?year=&orgId= → .xlsx 两个 sheet（§45.4） */
    @GetMapping("/yearly/export")
    public void yearlyExport(@RequestParam(required = false) Integer year,
                             @RequestParam(required = false) Long orgId,
                             HttpServletResponse resp) throws IOException {
        PersonStatusService.ExportFile file = service.yearlyExport(year, orgId);
        resp.setContentType(XLSX_MIME);
        resp.setHeader("Content-Disposition", disposition("person-status-yearly.xlsx", file.fileName()));
        resp.setHeader("Cache-Control", "no-store");
        resp.setContentLength(file.bytes().length);
        resp.getOutputStream().write(file.bytes());
        resp.flushBuffer();
        log.info("导出人员在位年度统计：{} 字节（{}）", file.bytes().length, file.fileName());
    }

    /**
     * GET /api/person-status/rate?orgId=&date=yyyy-MM-dd → 在位率统计（增补 v2 §43.2）。
     * 人员范围按 §42 组织范围收口，统计基于 §41.2 可见的记录；date 缺省=当天。
     */
    @GetMapping("/rate")
    public Map<String, Object> rate(@RequestParam(required = false) Long orgId,
                                    @RequestParam(required = false) String date) {
        return ApiResult.ok(service.rate(orgId, date));
    }

    /** GET /api/person-status/export → .xlsx（10 列 +「审核状态」「退回原因」，昨天/明天整行黄/红） */
    @GetMapping("/export")
    public void export(@RequestParam(required = false) Long orgId,
                       @RequestParam(required = false) String category,
                       @RequestParam(required = false) String typeCode,
                       @RequestParam(required = false) String from,
                       @RequestParam(required = false) String to,
                       @RequestParam(required = false) String keyword,
                       @RequestParam(required = false) String reviewStatus,
                       @RequestParam(required = false) String backed,
                       @RequestParam(required = false) String phase,
                       HttpServletResponse resp) throws IOException {
        PersonStatusService.ExportFile file =
                service.export(orgId, category, typeCode, from, to, keyword, reviewStatus, backed, phase);
        resp.setContentType(XLSX_MIME);
        resp.setHeader("Content-Disposition", disposition("person-status.xlsx", file.fileName()));
        resp.setHeader("Cache-Control", "no-store");
        resp.setContentLength(file.bytes().length);
        resp.getOutputStream().write(file.bytes());
        resp.flushBuffer();
        log.info("导出人员在位状态：{} 字节（{}）", file.bytes().length, file.fileName());
    }

    /** POST /api/person-status/import?orgId=（multipart，匹配键=姓名，§38.5） */
    @PostMapping("/import")
    public Map<String, Object> importFile(
            @RequestParam(value = "file", required = false) MultipartFile file,
            @RequestParam(value = "excel", required = false) MultipartFile excel,
            @RequestParam(required = false) Long orgId) {
        MultipartFile f = file != null ? file : excel;
        return ApiResult.ok(service.importFile(f, orgId));
    }

    private static String disposition(String asciiName, String cnName) {
        String encoded = URLEncoder.encode(cnName, StandardCharsets.UTF_8).replace("+", "%20");
        return "attachment; filename=\"" + asciiName + "\"; filename*=UTF-8''" + encoded;
    }
}
