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
 * 领导（GUEST）批示：仅领导可写，**与备注独立成表**。
 * <p>{@code (notice_id, user_id)} 唯一：一个账号对一条通知只有一条批示，再写即覆盖自己那条。
 * <p>可见范围：{@code level=HQ} 的批示所有账号可见，
 * 其余只有 {@code org_id} 相同的账号互见 —— 即严格对下、部门与技术组互不可见。
 * <p>与 {@link NoticeRemark} 的分界：批示写入**没有任何副作用**（不改签收状态、不挂「有改动」标记）。
 */
@Entity
@Table(name = "notice_annotation",
        uniqueConstraints = @UniqueConstraint(name = "uk_notice_annotation_notice_user",
                columnNames = {"notice_id", "user_id"}))
public class NoticeAnnotation {

    /** 中心级访客 */
    public static final String LEVEL_HQ = "HQ";
    /** 部门级访客 */
    public static final String LEVEL_DEPT = "DEPT";
    /** 技术组访客 */
    public static final String LEVEL_TECH = "TECH";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "notice_id", nullable = false)
    private Long noticeId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** 写入时快照的单位名 */
    @Column(name = "org_name", length = 100)
    private String orgName;

    /** 写入时快照的单位 id：可见性过滤只看这一列，不看组织名 */
    @Column(name = "org_id")
    private Long orgId;

    @Column(name = "display_name", length = 50)
    private String displayName;

    /** 写入时快照的级别：{@link #LEVEL_HQ} / {@link #LEVEL_DEPT} / {@link #LEVEL_TECH} */
    @Column(name = "level", length = 10)
    private String level;

    @Column(name = "content", length = 2000)
    private String content;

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

    public Long getNoticeId() {
        return noticeId;
    }

    public void setNoticeId(Long noticeId) {
        this.noticeId = noticeId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getOrgName() {
        return orgName;
    }

    public void setOrgName(String orgName) {
        this.orgName = orgName;
    }

    public Long getOrgId() {
        return orgId;
    }

    public void setOrgId(Long orgId) {
        this.orgId = orgId;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getLevel() {
        return level;
    }

    public void setLevel(String level) {
        this.level = level;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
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
