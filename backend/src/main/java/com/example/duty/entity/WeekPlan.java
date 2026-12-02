package com.example.duty.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 周工作安排（增补 v2 §24.4）：技术组专属，一个账号一周一条。
 * <p>{@code (owner_user_id, week_start)} 唯一，week_start 固定为周一。
 */
@Entity
@Table(name = "week_plan",
        uniqueConstraints = @UniqueConstraint(name = "uk_week_plan_owner_week",
                columnNames = {"owner_user_id", "week_start"}))
public class WeekPlan {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 归属账号（技术组账号），只能操作自己的周 */
    @Column(name = "owner_user_id", nullable = false)
    private Long ownerUserId;

    /** 该周的周一 */
    @Column(name = "week_start", nullable = false)
    private LocalDate weekStart;

    /** 每周备注（增补 v2 §29.1）：整周一条，可空，最长 2000 */
    @Column(name = "remark", length = 2000)
    private String remark;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getOwnerUserId() {
        return ownerUserId;
    }

    public void setOwnerUserId(Long ownerUserId) {
        this.ownerUserId = ownerUserId;
    }

    public LocalDate getWeekStart() {
        return weekStart;
    }

    public void setWeekStart(LocalDate weekStart) {
        this.weekStart = weekStart;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
