package com.example.duty.service;

import com.example.duty.entity.SysLog;
import com.example.duty.repo.SysLogRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 操作留痕（sys_log）。留痕失败绝不影响主流程。
 */
@Service
public class LogService {

    private static final Logger log = LoggerFactory.getLogger(LogService.class);

    private final SysLogRepository repo;

    public LogService(SysLogRepository repo) {
        this.repo = repo;
    }

    public void write(Long userId, String username, String action, String target, String detail) {
        try {
            SysLog row = new SysLog();
            row.setUserId(userId);
            row.setUsername(cut(username, 50));
            row.setAction(cut(action, 50));
            row.setTarget(cut(target, 100));
            row.setDetail(cut(detail, 1000));
            row.setCreatedAt(LocalDateTime.now());
            repo.save(row);
        } catch (Exception e) {
            log.warn("写操作日志失败 action={} target={} : {}", action, target, e.getMessage());
        }
    }

    private static String cut(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
