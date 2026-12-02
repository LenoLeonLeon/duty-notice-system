package com.example.duty.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 通知主体。content 必须 LONGTEXT，不加长度限制、不截断。
 */
@Entity
@Table(name = "notice")
public class Notice {

    /** 可见范围常量（增补 v2 §25.7） */
    public static final String SCOPE_SHARED = "SHARED";
    public static final String SCOPE_PRIVATE = "PRIVATE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "title", length = 200)
    private String title;

    /** 通知正文，LONGTEXT，无长度限制 */
    @Column(name = "content", columnDefinition = "LONGTEXT")
    private String content;

    /** 安全生产 / 宣传文化 / 物资保障 / 其他 */
    @Column(name = "category", length = 20)
    private String category;

    @Column(name = "note", length = 2000)
    private String note;

    /** LONG / SHORT，读取时按 R3 重算后落库 */
    @Column(name = "work_type", length = 10)
    private String workType;

    /** FAR_SINGLE / MULTI / NONE */
    @Column(name = "work_type_sub", length = 20)
    private String workTypeSub;

    @Column(name = "prev_work_type", length = 10)
    private String prevWorkType;

    @Column(name = "work_type_changed")
    private Boolean workTypeChanged = Boolean.FALSE;

    @Column(name = "creator_id")
    private Long creatorId;

    /**
     * 通知日期（增补 v2 §24.1）：录入/补录时指定的那一天，缺省=录入当天。
     * <p>列表 Tab（today/earlier）与值班日记二/三章一律按它判定；
     * {@code created_at} 仍记录真实提交时间，只用于「录入时间」展示与默认排序。
     */
    @Column(name = "notice_date")
    private LocalDate noticeDate;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "complete")
    private Boolean complete = Boolean.FALSE;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    @Column(name = "completed_by")
    private Long completedBy;

    /** 软删除标记（增补 v2 §18.3）：TRUE = 已放入回收站，所有业务查询都要过滤掉 */
    @Column(name = "deleted", columnDefinition = "BIT(1) DEFAULT 0")
    private Boolean deleted = Boolean.FALSE;

    /** 放入回收站的时间；自动清理按它算保留期 */
    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    /** 放入回收站的操作人 */
    @Column(name = "deleted_by")
    private Long deletedBy;

    /**
     * 可见范围（增补 v2 §25.7）：{@code SHARED} 中心/管理员录入，按接收单位可见（现有行为）；
     * {@code PRIVATE} 部门/技术组录入，仅创建者可见。存量行一律视为 SHARED。
     */
    @Column(name = "scope", length = 10)
    private String scope = SCOPE_SHARED;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }

    public String getWorkType() {
        return workType;
    }

    public void setWorkType(String workType) {
        this.workType = workType;
    }

    public String getWorkTypeSub() {
        return workTypeSub;
    }

    public void setWorkTypeSub(String workTypeSub) {
        this.workTypeSub = workTypeSub;
    }

    public String getPrevWorkType() {
        return prevWorkType;
    }

    public void setPrevWorkType(String prevWorkType) {
        this.prevWorkType = prevWorkType;
    }

    public Boolean getWorkTypeChanged() {
        return workTypeChanged;
    }

    public void setWorkTypeChanged(Boolean workTypeChanged) {
        this.workTypeChanged = workTypeChanged;
    }

    public Long getCreatorId() {
        return creatorId;
    }

    public void setCreatorId(Long creatorId) {
        this.creatorId = creatorId;
    }

    public LocalDate getNoticeDate() {
        return noticeDate;
    }

    public void setNoticeDate(LocalDate noticeDate) {
        this.noticeDate = noticeDate;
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

    public Boolean getComplete() {
        return complete;
    }

    public void setComplete(Boolean complete) {
        this.complete = complete;
    }

    public LocalDateTime getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(LocalDateTime completedAt) {
        this.completedAt = completedAt;
    }

    public Long getCompletedBy() {
        return completedBy;
    }

    public void setCompletedBy(Long completedBy) {
        this.completedBy = completedBy;
    }

    public Boolean getDeleted() {
        return deleted;
    }

    public void setDeleted(Boolean deleted) {
        this.deleted = deleted;
    }

    /** 兼容旧的 NULL 值：只有明确为 TRUE 才算已删除 */
    public boolean isRecycled() {
        return Boolean.TRUE.equals(deleted);
    }

    public LocalDateTime getDeletedAt() {
        return deletedAt;
    }

    public void setDeletedAt(LocalDateTime deletedAt) {
        this.deletedAt = deletedAt;
    }

    public Long getDeletedBy() {
        return deletedBy;
    }

    public void setDeletedBy(Long deletedBy) {
        this.deletedBy = deletedBy;
    }

    public String getScope() {
        return scope;
    }

    public void setScope(String scope) {
        this.scope = scope;
    }

    /** 只有明确为 PRIVATE 才算私有：存量 NULL 一律按 SHARED 处理（§25.7）。 */
    public boolean isPrivateScope() {
        return SCOPE_PRIVATE.equals(scope);
    }
}
