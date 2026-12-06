package com.example.duty.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * 备份按月留存：{@code period = yyyy-MM}，{@code retain = 1} 表示该月受保护、不允许删除。
 * 表由 JPA {@code ddl-auto=update} 自动建。
 */
@Entity
@Table(name = "backup_month")
public class BackupMonth {

    /** yyyy-MM，主键 */
    @Id
    @Column(name = "period", length = 7)
    private String period;

    /** 0 可删 / 1 留存保护 */
    @Column(name = "retain", columnDefinition = "tinyint")
    private Integer retain;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    public String getPeriod() {
        return period;
    }

    public void setPeriod(String period) {
        this.period = period;
    }

    public Integer getRetain() {
        return retain;
    }

    public void setRetain(Integer retain) {
        this.retain = retain;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
