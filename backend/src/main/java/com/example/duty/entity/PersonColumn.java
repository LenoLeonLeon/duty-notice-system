package com.example.duty.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.LocalDateTime;

/**
 * 人员名册的列定义——增补 v2 §37.2。
 *
 * <p>只存**自定义列**（{@code is_custom=1}）：固定列由 {@code PersonService} 里的常量定义
 * （契约 37.2 明列「固定列」，不可增删改列名），不落库，避免启动期播种与迁移风险。
 * {@code GET /api/persons/columns} 返回「固定列 + 自定义列」，导出/导入表头取自同一份定义。
 *
 * <p>自定义列**全局共享**（{@code org_id} 只记录创建者归属，查询不按组织过滤）：
 * 导出的表头必须对所有单位一致，否则同一份导出文件无法在别的单位导入。
 */
@Entity
@Table(name = "person_column",
        uniqueConstraints = @UniqueConstraint(name = "uk_person_column_key", columnNames = "col_key"),
        indexes = @Index(name = "idx_person_column_org_id", columnList = "org_id"))
public class PersonColumn {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 创建者归属单位（仅留痕，不参与查询过滤） */
    @Column(name = "org_id")
    private Long orgId;

    /** 列键：英文/数字下划线，存到 person_extra.col_key */
    @Column(name = "col_key", nullable = false, length = 64)
    private String colKey;

    /** 列名（导出表头） */
    @Column(name = "col_label", nullable = false, length = 64)
    private String colLabel;

    /** 默认是否显示 */
    @Column(name = "visible_default", nullable = false)
    private Boolean visibleDefault = Boolean.TRUE;

    @Column(name = "sort_no", nullable = false)
    private Integer sortNo;

    /** 1=自定义列（固定列不落库，见类注释） */
    @Column(name = "is_custom", nullable = false)
    private Boolean isCustom = Boolean.TRUE;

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

    public String getColKey() {
        return colKey;
    }

    public void setColKey(String colKey) {
        this.colKey = colKey;
    }

    public String getColLabel() {
        return colLabel;
    }

    public void setColLabel(String colLabel) {
        this.colLabel = colLabel;
    }

    public Boolean getVisibleDefault() {
        return visibleDefault;
    }

    public void setVisibleDefault(Boolean visibleDefault) {
        this.visibleDefault = visibleDefault;
    }

    public Integer getSortNo() {
        return sortNo;
    }

    public void setSortNo(Integer sortNo) {
        this.sortNo = sortNo;
    }

    public Boolean getIsCustom() {
        return isCustom;
    }

    public void setIsCustom(Boolean isCustom) {
        this.isCustom = isCustom;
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
