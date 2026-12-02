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
 * 接收单位状态：UNVIEWED → VIEWED → ACCEPTED → DONE。
 */
@Entity
@Table(name = "notice_recipient",
        uniqueConstraints = @UniqueConstraint(name = "uk_notice_org", columnNames = {"notice_id", "org_id"}))
public class NoticeRecipient {

    public static final String UNVIEWED = "UNVIEWED";
    public static final String VIEWED = "VIEWED";
    public static final String ACCEPTED = "ACCEPTED";
    public static final String DONE = "DONE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "notice_id", nullable = false)
    private Long noticeId;

    @Column(name = "org_id", nullable = false)
    private Long orgId;

    @Column(name = "status", length = 20)
    private String status = UNVIEWED;

    @Column(name = "viewed_at")
    private LocalDateTime viewedAt;

    @Column(name = "accepted_at")
    private LocalDateTime acceptedAt;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    /** 中心点过提醒且下级未看 */
    @Column(name = "remind_flag")
    private Boolean remindFlag = Boolean.FALSE;

    @Column(name = "reminded_at")
    private LocalDateTime remindedAt;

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

    public Long getOrgId() {
        return orgId;
    }

    public void setOrgId(Long orgId) {
        this.orgId = orgId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public LocalDateTime getViewedAt() {
        return viewedAt;
    }

    public void setViewedAt(LocalDateTime viewedAt) {
        this.viewedAt = viewedAt;
    }

    public LocalDateTime getAcceptedAt() {
        return acceptedAt;
    }

    public void setAcceptedAt(LocalDateTime acceptedAt) {
        this.acceptedAt = acceptedAt;
    }

    public LocalDateTime getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(LocalDateTime completedAt) {
        this.completedAt = completedAt;
    }

    public Boolean getRemindFlag() {
        return remindFlag;
    }

    public void setRemindFlag(Boolean remindFlag) {
        this.remindFlag = remindFlag;
    }

    public LocalDateTime getRemindedAt() {
        return remindedAt;
    }

    public void setRemindedAt(LocalDateTime remindedAt) {
        this.remindedAt = remindedAt;
    }
}
