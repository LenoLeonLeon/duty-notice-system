package com.example.duty.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * 事项记录：中心级账号自填的 5 列表格（序号/日期/事项/经办人/备注）。
 * <p>按 user_id 隔离，每个账号只管自己的行；sort_no 从 1 递增、删除后重排不留空洞。
 * <p>date_text 是**自由文本**（"11.20""11月25日"都允许），不做日期解析。
 */
@Entity
@Table(name = "item_record",
        indexes = @Index(name = "idx_item_record_user_id", columnList = "user_id"))
public class ItemRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 归属账号（中心级），按当前登录账号隔离 */
    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** 行序，从 1 递增 */
    @Column(name = "sort_no", nullable = false)
    private Integer sortNo;

    /** 日期，自由文本 */
    @Column(name = "date_text", length = 50)
    private String dateText;

    /** 事项 */
    @Column(name = "item", length = 500)
    private String item;

    /** 经办人 */
    @Column(name = "handler", length = 100)
    private String handler;

    /** 备注 */
    @Column(name = "note", length = 1000)
    private String note;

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

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public Integer getSortNo() {
        return sortNo;
    }

    public void setSortNo(Integer sortNo) {
        this.sortNo = sortNo;
    }

    public String getDateText() {
        return dateText;
    }

    public void setDateText(String dateText) {
        this.dateText = dateText;
    }

    public String getItem() {
        return item;
    }

    public void setItem(String item) {
        this.item = item;
    }

    public String getHandler() {
        return handler;
    }

    public void setHandler(String handler) {
        this.handler = handler;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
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
