package com.example.duty.controller;

import com.example.duty.common.ApiResult;
import com.example.duty.service.AttendService;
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

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 参会任务统计表（增补 v2 §26.3，技术组专属）：8 个接口。
 *
 * <p>权限与数据隔离都在 {@code AttendService} 里收口（DEPT + 组织名含「技术组」，按 org_id 隔离）。
 */
@RestController
@RequestMapping("/api/attend")
public class AttendController {

    private static final Logger log = LoggerFactory.getLogger(AttendController.class);

    private static final String XLSX_MIME =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final AttendService service;

    public AttendController(AttendService service) {
        this.service = service;
    }

    // ==================== 人员名单 ====================

    @GetMapping("/persons")
    public Map<String, Object> persons() {
        return ApiResult.ok(service.listPersons());
    }

    @PostMapping("/persons")
    public Map<String, Object> addPerson(@RequestBody(required = false) Map<String, Object> body) {
        return ApiResult.ok(service.addPerson(body));
    }

    @DeleteMapping("/persons/{id}")
    public Map<String, Object> deletePerson(@PathVariable Long id) {
        return ApiResult.ok(service.deletePerson(id));
    }

    // ==================== 记录 ====================

    @GetMapping("/records")
    public Map<String, Object> records(
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String onlyWithRecords,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return ApiResult.ok(service.query(type, keyword, onlyWithRecords, from, to));
    }

    @PostMapping("/records")
    public Map<String, Object> createRecord(@RequestBody(required = false) Map<String, Object> body) {
        return ApiResult.ok(service.createRecord(body));
    }

    @PutMapping("/records/{id}")
    public Map<String, Object> updateRecord(@PathVariable Long id,
                                            @RequestBody(required = false) Map<String, Object> body) {
        return ApiResult.ok(service.updateRecord(id, body));
    }

    @DeleteMapping("/records/{id}")
    public Map<String, Object> deleteRecord(@PathVariable Long id) {
        return ApiResult.ok(service.deleteRecord(id));
    }

    // ==================== 导出 ====================

    /** GET /api/attend/export → .xlsx 矩阵（筛选参数与 GET /records 一致） */
    @GetMapping("/export")
    public void export(@RequestParam(required = false) String type,
                       @RequestParam(required = false) String keyword,
                       @RequestParam(required = false) String onlyWithRecords,
                       @RequestParam(required = false) String from,
                       @RequestParam(required = false) String to,
                       HttpServletResponse resp) throws IOException {
        AttendService.ExportFile file = service.export(type, keyword, onlyWithRecords, from, to);
        resp.setContentType(XLSX_MIME);
        resp.setHeader("Content-Disposition", disposition("attend.xlsx", file.fileName()));
        resp.setHeader("Cache-Control", "no-store");
        resp.setContentLength(file.bytes().length);
        resp.getOutputStream().write(file.bytes());
        resp.flushBuffer();
        log.info("导出参会任务统计表：{} 字节（{}）", file.bytes().length, file.fileName());
    }

    /**
     * {@code filename*=UTF-8''<百分号编码>}（RFC 6266）。
     * 中文**不能**直接进 {@code filename=}：HTTP 头只允许 ISO-8859-1，Tomcat 会整条丢弃该头。
     */
    private static String disposition(String asciiName, String cnName) {
        String encoded = URLEncoder.encode(cnName, StandardCharsets.UTF_8).replace("+", "%20");
        return "attachment; filename=\"" + asciiName + "\"; filename*=UTF-8''" + encoded;
    }
}
