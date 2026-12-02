package com.example.duty.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * 参会任务统计表的人员名单（增补 v2 §26.2）。
 *
 * <p>数据按 <b>组织</b> 隔离：{@code org_id} 固定为「技术组」，同单位的多个账号共享同一份名单。
 * 删除走软删（{@code deleted=1}），已有历史记录靠 {@code attend_record.person_name} 冗余保留。
 */
@Entity
@Table(name = "attend_person")
public class AttendPerson {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "org_id", nullable = false)
    private Long orgId;

    @Column(name = "name", length = 100, nullable = false)
    private String name;

    @Column(name = "sort_no")
    private Integer sortNo;

    /** 0=正常，1=已软删 */
    @Column(name = "deleted", nullable = false)
    private Integer deleted = 0;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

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

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Integer getSortNo() {
        return sortNo;
    }

    public void setSortNo(Integer sortNo) {
        this.sortNo = sortNo;
    }

    public Integer getDeleted() {
        return deleted;
    }

    public void setDeleted(Integer deleted) {
        this.deleted = deleted;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
