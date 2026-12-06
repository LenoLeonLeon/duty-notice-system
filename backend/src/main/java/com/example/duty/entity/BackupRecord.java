package com.example.duty.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * 备份记录：ROLLING / YEARLY / MANUAL。
 */
@Entity
@Table(name = "backup_record")
public class BackupRecord {

    public static final String TYPE_ROLLING = "ROLLING";
    public static final String TYPE_YEARLY = "YEARLY";
    public static final String TYPE_MANUAL = "MANUAL";

    public static final String STATUS_OK = "OK";
    public static final String STATUS_FAIL = "FAIL";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "backup_type", length = 20)
    private String backupType;

    @Column(name = "file_path", length = 500)
    private String filePath;

    /**
     * 归档月份 yyyy-MM。
     * 新记录一律写入；旧记录为 null，统计时按 started_at 推导，不回填不迁移。
     */
    @Column(name = "period", length = 7)
    private String period;

    @Column(name = "size_bytes")
    private Long sizeBytes;

    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @Column(name = "finished_at")
    private LocalDateTime finishedAt;

    @Column(name = "status", length = 10)
    private String status;

    @Column(name = "message", length = 500)
    private String message;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getBackupType() {
        return backupType;
    }

    public void setBackupType(String backupType) {
        this.backupType = backupType;
    }

    public String getFilePath() {
        return filePath;
    }

    public void setFilePath(String filePath) {
        this.filePath = filePath;
    }

    public String getPeriod() {
        return period;
    }

    public void setPeriod(String period) {
        this.period = period;
    }

    public Long getSizeBytes() {
        return sizeBytes;
    }

    public void setSizeBytes(Long sizeBytes) {
        this.sizeBytes = sizeBytes;
    }

    public LocalDateTime getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(LocalDateTime startedAt) {
        this.startedAt = startedAt;
    }

    public LocalDateTime getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(LocalDateTime finishedAt) {
        this.finishedAt = finishedAt;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }
}
