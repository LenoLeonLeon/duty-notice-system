package com.example.duty.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.LocalDateTime;

/**
 * 周工作安排模板：**单位共用一套**，按 {@code org_id} 唯一。
 * <p>模板只存「星期几 × 上下午 + 内容 + 人员」，不绑定具体日期，套用到某一周时按日期自动对应。
 */
@Entity
@Table(name = "week_plan_template",
        uniqueConstraints = @UniqueConstraint(name = "uk_week_plan_template_org",
                columnNames = {"org_id"}))
public class WeekPlanTemplate {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 归属单位（当前账号的 org_id），一个单位只有一条模板 */
    @Column(name = "org_id", nullable = false)
    private Long orgId;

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

    public Long getOrgId() {
        return orgId;
    }

    public void setOrgId(Long orgId) {
        this.orgId = orgId;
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
