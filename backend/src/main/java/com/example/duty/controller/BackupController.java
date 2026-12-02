package com.example.duty.controller;

import com.example.duty.common.ApiResult;
import com.example.duty.common.AuthContext;
import com.example.duty.entity.BackupRecord;
import com.example.duty.service.BackupService;
import com.example.duty.service.DateParser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 备份接口（仅 ADMIN）。
 */
@RestController
@RequestMapping("/api/backups")
public class BackupController {

    private final BackupService backupService;

    public BackupController(BackupService backupService) {
        this.backupService = backupService;
    }

    /** 最近 30 条备份记录。 */
    @GetMapping
    public Map<String, Object> list() {
        AuthContext.requireAdmin();
        List<Map<String, Object>> items = new ArrayList<>();
        for (BackupRecord r : backupService.recent()) {
            items.add(view(r));
        }
        return ApiResult.ok(items);
    }

    /** 手动触发一次滚动备份（覆盖 rolling.sql.gz）。 */
    @PostMapping("/run")
    public Map<String, Object> run() {
        AuthContext.requireAdmin();
        return ApiResult.ok(view(backupService.doRolling()));
    }

    /** 立即存年度快照（已存在不覆盖）。 */
    @PostMapping("/yearly")
    public Map<String, Object> yearly() {
        AuthContext.requireAdmin();
        return ApiResult.ok(view(backupService.ensureYearly()));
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
        return m;
    }
}
