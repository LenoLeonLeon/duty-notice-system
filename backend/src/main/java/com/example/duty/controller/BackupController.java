package com.example.duty.controller;

import com.example.duty.common.ApiResult;
import com.example.duty.common.AuthContext;
import com.example.duty.entity.BackupMonth;
import com.example.duty.entity.BackupRecord;
import com.example.duty.service.BackupService;
import com.example.duty.service.DateParser;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 备份接口（仅 ADMIN，//）。
 */
@RestController
@RequestMapping("/api/backups")
public class BackupController {

    private final BackupService backupService;

    public BackupController(BackupService backupService) {
        this.backupService = backupService;
    }

    /** 最近 30 条备份记录；带 {@code ?period=yyyy-MM} 时返回该月记录。 */
    @GetMapping
    public Map<String, Object> list(@RequestParam(value = "period", required = false) String period) {
        AuthContext.requireAdmin();
        List<BackupRecord> rows = (period == null || period.isBlank())
                ? backupService.recent() : backupService.listByPeriod(period);
        List<Map<String, Object>> items = new ArrayList<>();
        for (BackupRecord r : rows) {
            items.add(view(r));
        }
        return ApiResult.ok(items);
    }

    /**
     * 备份状态：只读，供 状态条显示 mysqldump 探测结果、执行间隔与静默期。
     * <p>纯读：不触发备份、不写 backup_record、不扫备份目录，只把 service 里已有的探测与配置状态如实转出。
     */
    @GetMapping("/status")
    public Map<String, Object> status() {
        AuthContext.requireAdmin();
        String dumpPath = backupService.getMysqldumpPath();
        boolean dumpAvailable = dumpPath != null && !dumpPath.isBlank();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", backupService.isEnabled());
        m.put("intervalSeconds", backupService.getRollingIntervalSeconds());
        m.put("quietStartHour", backupService.getQuietStartHour());
        m.put("quietEndHour", backupService.getQuietEndHour());
        m.put("inQuietPeriod", backupService.inQuietPeriod());
        m.put("mysqldumpAvailable", dumpAvailable);
        // 未探测到时按契约返回 null（不是空串），前端据此显示「未探测到」
        m.put("mysqldumpPath", dumpAvailable ? dumpPath : null);
        m.put("detectMessage", backupService.getDetectMessage());
        return ApiResult.ok(m);
    }

    /** 刷新最新快照（覆盖 rolling.sql.gz），同时刷新当日日份与当月月份。 */
    @PostMapping("/run")
    public Map<String, Object> run() {
        AuthContext.requireAdmin();
        return ApiResult.ok(view(backupService.triggerRolling()));
    }

    /** 手动备份：backups/&lt;yyyy-MM&gt;/manual-&lt;yyyyMMddHHmmss&gt;.sql.gz，不覆盖。 */
    @PostMapping("/manual")
    public Map<String, Object> manual() {
        AuthContext.requireAdmin();
        return ApiResult.ok(view(backupService.triggerManual()));
    }

    /** 立即存年度快照（已存在不覆盖）。 */
    @PostMapping("/yearly")
    public Map<String, Object> yearly() {
        AuthContext.requireAdmin();
        return ApiResult.ok(view(backupService.triggerYearly()));
    }

    /** 月份聚合：以磁盘目录扫描为准，retain 取自 backup_month（无记录视为 0），按 period 倒序。 */
    @GetMapping("/months")
    public Map<String, Object> months() {
        AuthContext.requireAdmin();
        List<Map<String, Object>> items = new ArrayList<>();
        for (BackupService.MonthStat s : backupService.monthStats()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("period", s.period());
            m.put("dailyCount", s.dailyCount());
            m.put("hasMonthly", s.hasMonthly());
            m.put("manualCount", s.manualCount());
            m.put("totalBytes", s.totalBytes());
            m.put("retain", s.retain());
            m.put("lastBackupAt", DateParser.format(s.lastBackupAt()));
            items.add(m);
        }
        return ApiResult.ok(items);
    }

    /** 设置/取消某月留存保护（retain=1 时该月不可删除）。 */
    @PostMapping("/months/{period}/retain")
    public Map<String, Object> setRetain(@PathVariable String period,
                                         @RequestBody(required = false) Map<String, Object> body) {
        AuthContext.requireAdmin();
        boolean retain = toBoolean(body == null ? null : body.get("retain"));
        BackupMonth mark = backupService.setRetain(period, retain);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("period", mark.getPeriod());
        m.put("retain", mark.getRetain() == null ? 0 : mark.getRetain());
        return ApiResult.ok(m);
    }

    /** 删除某月：月份目录下全部 .sql.gz 与对应 backup_record 行；retain=1 拒绝。 */
    @DeleteMapping("/months/{period}")
    public Map<String, Object> deleteMonth(@PathVariable String period) {
        AuthContext.requireAdmin();
        BackupService.DeleteResult r = backupService.deleteMonth(period);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("period", r.period());
        m.put("deletedFiles", r.deletedFiles());
        m.put("deletedRecords", r.deletedRecords());
        return ApiResult.ok(m);
    }

    private Map<String, Object> view(BackupRecord r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("backupType", r.getBackupType());
        m.put("filePath", r.getFilePath());
        m.put("sizeBytes", r.getSizeBytes());
        m.put("startedAt", DateParser.format(r.getStartedAt()));
        m.put("finishedAt", DateParser.format(r.getFinishedAt()));
        m.put("status", r.getStatus());
        m.put("message", r.getMessage());
        m.put("period", r.getPeriod());
        return m;
    }

    /** body 里的 retain 允许 true/false、1/0、"true"/"false"。 */
    private static boolean toBoolean(Object value) {
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof Number n) {
            return n.intValue() != 0;
        }
        return value != null && "true".equalsIgnoreCase(value.toString().trim());
    }
}
