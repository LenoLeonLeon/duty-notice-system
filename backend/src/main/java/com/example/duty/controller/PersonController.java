package com.example.duty.controller;

import com.example.duty.common.ApiResult;
import com.example.duty.common.BizException;
import com.example.duty.service.PersonService;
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
 * 人员管理 · 板块一「人员信息」（增补 v2 §37.2 / §37.4）。
 *
 * <p>读：ADMIN / HQ / DEPT / GUEST；写：ADMIN / HQ（部门只读、访客被拦截器拦）。
 * 权限与数据范围判定都在 {@link PersonService} 内。
 */
@RestController
@RequestMapping("/api/persons")
public class PersonController {

    private static final Logger log = LoggerFactory.getLogger(PersonController.class);

    private static final String XLSX_MIME =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final PersonService service;

    public PersonController(PersonService service) {
        this.service = service;
    }

    // ==================== 人员 ====================

    /** 列表；{@code personType=OFFICER|SOLDIER|NONE} 按人员类别筛选（非法值 400，§42.3）。 */
    @GetMapping
    public Map<String, Object> list(@RequestParam(required = false) Long orgId,
                                    @RequestParam(required = false) String keyword,
                                    @RequestParam(required = false) String personType,
                                    @RequestParam(required = false) Integer page,
                                    @RequestParam(required = false) Integer size) {
        return ApiResult.ok(service.list(orgId, keyword, personType, page, size));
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

    // ==================== 列定义 ====================

    /** 固定列 + 自定义列（前端「列设置」用；可见性按账号记在 localStorage） */
    @GetMapping("/columns")
    public Map<String, Object> columns() {
        return ApiResult.ok(service.listColumns());
    }

    @PostMapping("/columns")
    public Map<String, Object> createColumn(@RequestBody(required = false) Map<String, Object> body) {
        return ApiResult.ok(service.createColumn(body));
    }

    @PutMapping("/columns/{id}")
    public Map<String, Object> updateColumn(@PathVariable Long id,
                                            @RequestBody(required = false) Map<String, Object> body) {
        return ApiResult.ok(service.updateColumn(id, body));
    }

    @DeleteMapping("/columns/{id}")
    public Map<String, Object> deleteColumn(@PathVariable Long id) {
        service.deleteColumn(id);
        return ApiResult.ok();
    }

    // ==================== 导出 / 导入 ====================

    /**
     * GET /api/persons/export → .xlsx。
     *
     * <p>表头：不传 {@code columns} 时 = 单位列（跨单位导出）+ 序号 + 固定列 + 自定义列 + 当前状态；
     * 传了 {@code columns}（逗号分隔的列 key，如 {@code seq,idCard,name,personType}）则**只导这些列且按该顺序**
     * （增补 v2 §47.3），未知 key 静默忽略。
     */
    @GetMapping("/export")
    public void export(@RequestParam(required = false) Long orgId,
                       @RequestParam(required = false) String keyword,
                       @RequestParam(required = false) String columns,
                       HttpServletResponse resp) throws IOException {
        PersonService.ExportFile file = service.export(orgId, keyword, parseColumns(columns));
        resp.setContentType(XLSX_MIME);
        resp.setHeader("Content-Disposition", disposition("persons.xlsx", file.fileName()));
        resp.setHeader("Cache-Control", "no-store");
        resp.setContentLength(file.bytes().length);
        resp.getOutputStream().write(file.bytes());
        resp.flushBuffer();
        log.info("导出人员信息：{} 字节（{}）", file.bytes().length, file.fileName());
    }

    /** POST /api/persons/import → multipart（xlsx / csv），按证件号 upsert */
    @PostMapping("/import")
    public Map<String, Object> importPersons(
            @RequestParam(value = "file", required = false) MultipartFile file,
            @RequestParam(value = "excel", required = false) MultipartFile excel,
            @RequestParam(required = false) Long orgId) {
        MultipartFile target = file != null ? file : excel;
        if (target == null) {
            throw new BizException(BizException.BAD_REQUEST, "请用 multipart 字段 file 上传 xlsx 或 csv");
        }
        return ApiResult.ok(service.importFile(target, orgId));
    }

    /**
     * {@code filename*=UTF-8''<百分号编码>}（RFC 6266）。
     * 中文不能直接进 {@code filename=}：HTTP 头只允许 ISO-8859-1，Tomcat 会整条丢弃该头。
     */
    private static String disposition(String asciiName, String cnName) {
        String encoded = URLEncoder.encode(cnName, StandardCharsets.UTF_8).replace("+", "%20");
        return "attachment; filename=\"" + asciiName + "\"; filename*=UTF-8''" + encoded;
    }

    /** {@code columns=seq,idCard,name} → ["seq","idCard","name"]；空串/空白 → null（走默认口径）。 */
    private static java.util.List<String> parseColumns(String columns) {
        if (columns == null || columns.isBlank()) {
            return null;
        }
        java.util.List<String> keys = new java.util.ArrayList<>();
        for (String k : columns.split(",")) {
            String t = k.trim();
            if (!t.isEmpty()) {
                keys.add(t);
            }
        }
        return keys.isEmpty() ? null : keys;
    }
}
