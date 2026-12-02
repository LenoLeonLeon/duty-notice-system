package com.example.duty.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 回收站自动清理（增补 v2 §18.3）：每天 03:00 物理删除超过保留期（app.notice.recycle-retain-days，
 * 默认 3 天）的软删除通知。清理逻辑与 POST /api/notices/recycle/cleanup 共用一份实现。
 */
@Component
public class RecycleCleanupTask {

    private static final Logger log = LoggerFactory.getLogger(RecycleCleanupTask.class);

    private final NoticeService noticeService;

    public RecycleCleanupTask(NoticeService noticeService) {
        this.noticeService = noticeService;
    }

    @Scheduled(cron = "0 0 3 * * *")
    public void cleanup() {
        try {
            noticeService.cleanupExpired(null, "system");
        } catch (Exception e) {
            log.error("回收站定时清理失败", e);
        }
    }
}
