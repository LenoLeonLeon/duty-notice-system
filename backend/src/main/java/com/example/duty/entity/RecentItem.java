package com.example.duty.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 近期事项：中心/部门/技术组各自梳理的重点事项，用于应对抽查。
 *
 * <p>与通知完全独立：条目手工填写，不引用通知、不自动同步。
 * <p>可见范围**仅本单位**：`org_id` 取自登录态，A 单位看不到 B 单位的条目。
 * <p>「近期」不按时间过滤，靠 {@code archived} 手动归档控制列表。
 */
@Entity
@Table(name = "recent_item",
        indexes = {
                @Index(name = "idx_recent_item_org", columnList = "org_id"),
                @Index(name = "idx_recent_item_org_archived", columnList = "org_id,archived")
        })
public class RecentItem {

    /** 落实情况：未落实 / 落实中 / 已落实 */
    public static final String PROGRESS_PENDING = "PENDING";
    public static final String PROGRESS_DOING = "DOING";
    public static final String PROGRESS_DONE = "DONE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 归属单位：一律取登录态，绝不从请求体接收 */
    @Column(name = "org_id", nullable = false)
    private Long orgId;

    @Column(name = "title", length = 200, nullable = false)
    private String title;

    @Column(name = "content", length = 2000)
    private String content;

    @Column(name = "category", length = 32)
    private String category;

    @Column(name = "item_date")
    private LocalDate itemDate;

    /** 应对要点：抽查时照着答的那几句话 */
    @Column(name = "key_points", length = 1000)
    private String keyPoints;

    @Column(name = "progress", length = 16)
    private String progress = PROGRESS_PENDING;

    /** 0 在办 / 1 已归档（手动归档，不按时间自动过期） */
    @Column(name = "archived")
    private Integer archived = 0;

    @Column(name = "creator_id")
    private Long creatorId;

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

    public LocalDate getItemDate() {
        return itemDate;
    }

    public void setItemDate(LocalDate itemDate) {
        this.itemDate = itemDate;
    }

    public String getKeyPoints() {
        return keyPoints;
    }

    public void setKeyPoints(String keyPoints) {
        this.keyPoints = keyPoints;
    }

    public String getProgress() {
        return progress;
    }

    public void setProgress(String progress) {
        this.progress = progress;
    }

    public Integer getArchived() {
        return archived;
    }

    public void setArchived(Integer archived) {
        this.archived = archived;
    }

    public Long getCreatorId() {
        return creatorId;
    }

    public void setCreatorId(Long creatorId) {
        this.creatorId = creatorId;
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
