package com.example.duty.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * 领导（GUEST）催办：仅领导可写，**只增不改不删**。
 * <p>一次催办一行，同一账号可对同一条通知反复催办（每次都新增）。
 * <p>与备注/批示的分界：催办写入**没有任何副作用** —— 不改签收状态、不触发 、不写 {@code notice_changed}。
 * <p>可见范围与批示同口径：{@code level=HQ} 全体可见，其余按 {@code org_id} 同单位互见。
 */
@Entity
@Table(name = "notice_urge")
public class NoticeUrge {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "notice_id", nullable = false)
    private Long noticeId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** 写入时快照的单位 id（可见性过滤只看这一列） */
    @Column(name = "org_id")
    private Long orgId;

    /** 写入时快照的级别：HQ / DEPT / TECH（与批示同口径） */
    @Column(name = "level", length = 10)
    private String level;

    @Column(name = "display_name", length = 50)
    private String displayName;

    @Column(name = "content", length = 200)
    private String content;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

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

    public Long getOrgId() {
        return orgId;
    }

    public void setOrgId(Long orgId) {
        this.orgId = orgId;
    }

    public String getLevel() {
        return level;
    }

    public void setLevel(String level) {
        this.level = level;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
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
}
