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
 * 人员信息（名册）——增补 v2 §37.2。
 *
 * <p>固定列与契约 37.2 一一对应：证件号 / 姓名 / 部职别 / 性别 / 政治面貌 / 籍贯 / 民族 /
 * 出生年月 / 入党(团)时间 / 文化程度 / 军衔等级 / 职务层级 / 待遇级别及时间 / 毕业院校 / 备注
 * （「序号」是渲染行号，不落库）。自定义列的值存 {@link PersonExtra}。
 *
 * <p>{@code id_card} **单位内唯一**：唯一性由 {@code PersonService} 在「未删除」范围内校验，
 * 不建库级唯一索引——软删后同一证件号必须能重新录入。
 */
@Entity
@Table(name = "person",
        indexes = {
                @Index(name = "idx_person_org_id", columnList = "org_id"),
                @Index(name = "idx_person_id_card", columnList = "id_card")
        })
public class Person {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 归属单位（org.id） */
    @Column(name = "org_id", nullable = false)
    private Long orgId;

    /** 证件号，单位内唯一，导入 upsert 的键 */
    @Column(name = "id_card", length = 64)
    private String idCard;

    @Column(name = "name", length = 64)
    private String name;

    /** 部职别 */
    @Column(name = "position", length = 128)
    private String position;

    /**
     * 人员类别（增补 v2 §42.1）：OFFICER=干部 / SOLDIER=战士 / null=未分类。
     * 未提供时按「部职别」关键字自动推断，见 {@code com.example.duty.common.PersonTypes}。
     */
    @Column(name = "person_type", length = 16)
    private String personType;

    @Column(name = "gender", length = 16)
    private String gender;

    /** 政治面貌 */
    @Column(name = "politics", length = 32)
    private String politics;

    /** 籍贯 */
    @Column(name = "native_place", length = 128)
    private String nativePlace;

    @Column(name = "nation", length = 32)
    private String nation;

    /** 出生年月，自由文本（1998-05 / 1998.05 / 1998年5月 都允许） */
    @Column(name = "birth_month", length = 32)
    private String birthMonth;

    /** 入党(团)时间，自由文本 */
    @Column(name = "party_join", length = 32)
    private String partyJoin;

    /** 文化程度 */
    @Column(name = "education", length = 32)
    private String education;

    /** 军衔等级 */
    @Column(name = "rank_grade", length = 64)
    private String rankGrade;

    /** 职务层级 */
    @Column(name = "duty_level", length = 64)
    private String dutyLevel;

    /** 待遇级别及时间 */
    @Column(name = "treatment", length = 128)
    private String treatment;

    /** 毕业院校 */
    @Column(name = "school", length = 128)
    private String school;

    @Column(name = "remark", length = 1000)
    private String remark;

    /** 行序，从 1 递增；导入新增追加到末尾 */
    @Column(name = "sort_no", nullable = false)
    private Integer sortNo;

    /** 软删标记（契约：删除为软删，不做物理删除） */
    @Column(name = "deleted", nullable = false)
    private Boolean deleted = Boolean.FALSE;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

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

    public String getIdCard() {
        return idCard;
    }

    public void setIdCard(String idCard) {
        this.idCard = idCard;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getPosition() {
        return position;
    }

    public void setPosition(String position) {
        this.position = position;
    }

    public String getPersonType() {
        return personType;
    }

    public void setPersonType(String personType) {
        this.personType = personType;
    }

    public String getGender() {
        return gender;
    }

    public void setGender(String gender) {
        this.gender = gender;
    }

    public String getPolitics() {
        return politics;
    }

    public void setPolitics(String politics) {
        this.politics = politics;
    }

    public String getNativePlace() {
        return nativePlace;
    }

    public void setNativePlace(String nativePlace) {
        this.nativePlace = nativePlace;
    }

    public String getNation() {
        return nation;
    }

    public void setNation(String nation) {
        this.nation = nation;
    }

    public String getBirthMonth() {
        return birthMonth;
    }

    public void setBirthMonth(String birthMonth) {
        this.birthMonth = birthMonth;
    }

    public String getPartyJoin() {
        return partyJoin;
    }

    public void setPartyJoin(String partyJoin) {
        this.partyJoin = partyJoin;
    }

    public String getEducation() {
        return education;
    }

    public void setEducation(String education) {
        this.education = education;
    }

    public String getRankGrade() {
        return rankGrade;
    }

    public void setRankGrade(String rankGrade) {
        this.rankGrade = rankGrade;
    }

    public String getDutyLevel() {
        return dutyLevel;
    }

    public void setDutyLevel(String dutyLevel) {
        this.dutyLevel = dutyLevel;
    }

    public String getTreatment() {
        return treatment;
    }

    public void setTreatment(String treatment) {
        this.treatment = treatment;
    }

    public String getSchool() {
        return school;
    }

    public void setSchool(String school) {
        this.school = school;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    public Integer getSortNo() {
        return sortNo;
    }

    public void setSortNo(Integer sortNo) {
        this.sortNo = sortNo;
    }

    public Boolean getDeleted() {
        return deleted;
    }

    public void setDeleted(Boolean deleted) {
        this.deleted = deleted;
    }

    public LocalDateTime getDeletedAt() {
        return deletedAt;
    }

    public void setDeletedAt(LocalDateTime deletedAt) {
        this.deletedAt = deletedAt;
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
