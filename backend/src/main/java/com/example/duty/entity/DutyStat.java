package com.example.duty.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * 公共勤务统计（增补 v2 §25.3）：共享表 —— 所有账号都能看到全部行，但改/删仅限本人那一行。
 */
@Entity
@Table(name = "duty_stat")
public class DutyStat {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 录入人：改/删的唯一依据 */
    @Column(name = "owner_user_id", nullable = false)
    private Long ownerUserId;

    /** 录入人姓名（列表展示，不做权限判断） */
    @Column(name = "owner_name", length = 50)
    private String ownerName;

    /** 一部 / 二部 / 技术组（选择项） */
    @Column(name = "unit", length = 50)
    private String unit;

    /** 纪律监督员 / 文体教员 / 大型勤务 / 小型勤务（选择项） */
    @Column(name = "duty_type", length = 20)
    private String dutyType;

    @Column(name = "person", length = 100)
    private String person;

    /** 时间描述，自由填写（如「11月10日上午」） */
    @Column(name = "time_text", length = 100)
    private String timeText;

    @Column(name = "note", length = 500)
    private String note;

    /** 录入单位 = 创建者所属组织名快照（增补 v2 §27.3，冗余防组织改名），不可编辑 */
    @Column(name = "entry_unit", length = 40)
    private String entryUnit;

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

    public String getOwnerName() {
        return ownerName;
    }

    public void setOwnerName(String ownerName) {
        this.ownerName = ownerName;
    }

    public String getUnit() {
        return unit;
    }

    public void setUnit(String unit) {
        this.unit = unit;
    }

    public String getDutyType() {
        return dutyType;
    }

    public void setDutyType(String dutyType) {
        this.dutyType = dutyType;
    }

    public String getPerson() {
        return person;
    }

    public void setPerson(String person) {
        this.person = person;
    }

    public String getTimeText() {
        return timeText;
    }

    public void setTimeText(String timeText) {
        this.timeText = timeText;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }

    public String getEntryUnit() {
        return entryUnit;
    }

    public void setEntryUnit(String entryUnit) {
        this.entryUnit = entryUnit;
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
