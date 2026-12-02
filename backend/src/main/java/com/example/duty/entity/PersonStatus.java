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
 * 人员在位状态——增补 v2 §37.3，字段改造按 §38.2。
 *
 * <p>填写的只能是记录所属单位的 DEPT 账号（一部/二部/技术组）；中心/管理员/访客只读。
 * 排序与整行配色都以 {@code fill_time} / 新时间字段为准，见 {@code PersonStatusService}。
 *
 * <p>旧字段（{@code state} / {@code change_date} / {@code destination} / {@code expect_back}）
 * 保留但**不再被新逻辑读写**：契约 §38.2 用新字段覆盖了它们的语义，留着只为不破坏存量表结构。
 */
@Entity
@Table(name = "person_status",
        indexes = {
                @Index(name = "idx_person_status_org_id", columnList = "org_id"),
                @Index(name = "idx_person_status_person_id", columnList = "person_id"),
                @Index(name = "idx_person_status_change_date", columnList = "change_date"),
                @Index(name = "idx_person_status_fill_time", columnList = "fill_time")
        })
public class PersonStatus {

    /** 分类（§38.2：由 type_code 推导，不接受用户直接选） */
    public static final String IN_PLACE = "IN_PLACE";
    public static final String ABSENT = "ABSENT";

    /** 审核状态（增补 v2 §41.1） */
    public static final String PENDING = "PENDING";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";

    /** 类型码（§38.2 五种） */
    public static final String TRIP = "TRIP";
    public static final String SECONDMENT = "SECONDMENT";
    public static final String LEAVE = "LEAVE";
    public static final String TRAINING = "TRAINING";
    public static final String HOSPITAL = "HOSPITAL";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "person_id", nullable = false)
    private Long personId;

    /** 记录所属单位（= 人员归属单位）；权限按它判，DEPT 只能动本单位 */
    @Column(name = "org_id", nullable = false)
    private Long orgId;

    // ==================== §38.2 新字段 ====================

    /** 人员在外地点 */
    @Column(name = "location", length = 128)
    private String location;

    /** IN_PLACE（在位）/ ABSENT（不在位），由 type_code 推导 */
    @Column(name = "category", length = 16)
    private String category;

    /** TRIP / SECONDMENT / LEAVE / TRAINING / HOSPITAL */
    @Column(name = "type_code", length = 16)
    private String typeCode;

    /** 具体原因 */
    @Column(name = "reason", length = 255)
    private String reason;

    /** 离队时间 */
    @Column(name = "leave_time")
    private LocalDateTime leaveTime;

    /** 归队时间（可空 = 未定） */
    @Column(name = "return_time")
    private LocalDateTime returnTime;

    /** 填写时间（空则 = 保存时刻；列表按它倒序） */
    @Column(name = "fill_time")
    private LocalDateTime fillTime;

    /** 联系电话 */
    @Column(name = "phone", length = 32)
    private String phone;

    /** 管理责任人 */
    @Column(name = "manager", length = 64)
    private String manager;

    @Column(name = "remark", length = 500)
    private String remark;

    /** 填报人账号 id */
    @Column(name = "filled_by")
    private Long filledBy;

    // ==================== §41.1 审核流字段 ====================

    /** PENDING（待审核）/ APPROVED（已通过）/ REJECTED（已退回） */
    @Column(name = "review_status", length = 16)
    private String reviewStatus;

    /** 审核人账号 id */
    @Column(name = "reviewed_by")
    private Long reviewedBy;

    /** 审核时间 */
    @Column(name = "reviewed_at")
    private LocalDateTime reviewedAt;

    /** 退回原因（仅 REJECTED 时有值） */
    @Column(name = "review_note", length = 255)
    private String reviewNote;

    // ==================== §44.2 归队确认字段 ====================

    /** 归队确认：0=未归队（默认，仍在列表里）/ 1=已归队（默认列表不再显示，保留历史） */
    @Column(name = "backed", nullable = false, columnDefinition = "tinyint(1) default 0")
    private Boolean backed = Boolean.FALSE;

    /** 归队确认时间 */
    @Column(name = "backed_at")
    private LocalDateTime backedAt;

    /** 归队确认账号 id */
    @Column(name = "backed_by")
    private Long backedBy;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    // ==================== §37.3 旧字段（保留，新逻辑不再读写） ====================

    /** 旧状态字段：保留列以免破坏存量表，新逻辑不再读写 */
    @Column(name = "state", length = 16)
    private String state;

    /** 旧变动日期：保留列，新逻辑不再读写 */
    @Column(name = "change_date")
    private LocalDate changeDate;

    /** 旧去向地点：保留列，新逻辑不再读写 */
    @Column(name = "destination", length = 128)
    private String destination;

    /** 旧预计归队：保留列，新逻辑不再读写 */
    @Column(name = "expect_back", length = 64)
    private String expectBack;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getPersonId() {
        return personId;
    }

    public void setPersonId(Long personId) {
        this.personId = personId;
    }

    public Long getOrgId() {
        return orgId;
    }

    public void setOrgId(Long orgId) {
        this.orgId = orgId;
    }

    public String getLocation() {
        return location;
    }

    public void setLocation(String location) {
        this.location = location;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public String getTypeCode() {
        return typeCode;
    }

    public void setTypeCode(String typeCode) {
        this.typeCode = typeCode;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public LocalDateTime getLeaveTime() {
        return leaveTime;
    }

    public void setLeaveTime(LocalDateTime leaveTime) {
        this.leaveTime = leaveTime;
    }

    public LocalDateTime getReturnTime() {
        return returnTime;
    }

    public void setReturnTime(LocalDateTime returnTime) {
        this.returnTime = returnTime;
    }

    public LocalDateTime getFillTime() {
        return fillTime;
    }

    public void setFillTime(LocalDateTime fillTime) {
        this.fillTime = fillTime;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public String getManager() {
        return manager;
    }

    public void setManager(String manager) {
        this.manager = manager;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    public Long getFilledBy() {
        return filledBy;
    }

    public void setFilledBy(Long filledBy) {
        this.filledBy = filledBy;
    }

    public String getReviewStatus() {
        return reviewStatus;
    }

    public void setReviewStatus(String reviewStatus) {
        this.reviewStatus = reviewStatus;
    }

    public Long getReviewedBy() {
        return reviewedBy;
    }

    public void setReviewedBy(Long reviewedBy) {
        this.reviewedBy = reviewedBy;
    }

    public LocalDateTime getReviewedAt() {
        return reviewedAt;
    }

    public void setReviewedAt(LocalDateTime reviewedAt) {
        this.reviewedAt = reviewedAt;
    }

    public String getReviewNote() {
        return reviewNote;
    }

    public void setReviewNote(String reviewNote) {
        this.reviewNote = reviewNote;
    }

    public Boolean getBacked() {
        return backed;
    }

    public void setBacked(Boolean backed) {
        this.backed = backed;
    }

    /** null 按未归队处理（升级前的存量行）。 */
    public boolean isBacked() {
        return Boolean.TRUE.equals(backed);
    }

    public LocalDateTime getBackedAt() {
        return backedAt;
    }

    public void setBackedAt(LocalDateTime backedAt) {
        this.backedAt = backedAt;
    }

    public Long getBackedBy() {
        return backedBy;
    }

    public void setBackedBy(Long backedBy) {
        this.backedBy = backedBy;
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

    public String getState() {
        return state;
    }

    public void setState(String state) {
        this.state = state;
    }

    public LocalDate getChangeDate() {
        return changeDate;
    }

    public void setChangeDate(LocalDate changeDate) {
        this.changeDate = changeDate;
    }

    public String getDestination() {
        return destination;
    }

    public void setDestination(String destination) {
        this.destination = destination;
    }

    public String getExpectBack() {
        return expectBack;
    }

    public void setExpectBack(String expectBack) {
        this.expectBack = expectBack;
    }
}
