package com.example.duty.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * 人员自定义列的取值——增补 v2 §37.2（{@code person_extra(person_id, col_key, col_value)}）。
 *
 * <p>一人一列一行；(person_id, col_key) 唯一，写入按此 upsert。
 */
@Entity
@Table(name = "person_extra",
        uniqueConstraints = @UniqueConstraint(name = "uk_person_extra_person_key",
                columnNames = {"person_id", "col_key"}),
        indexes = @Index(name = "idx_person_extra_person_id", columnList = "person_id"))
public class PersonExtra {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "person_id", nullable = false)
    private Long personId;

    /** 对应的 person_column.col_key */
    @Column(name = "col_key", nullable = false, length = 64)
    private String colKey;

    @Column(name = "col_value", length = 500)
    private String colValue;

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

    public String getColKey() {
        return colKey;
    }

    public void setColKey(String colKey) {
        this.colKey = colKey;
    }

    public String getColValue() {
        return colValue;
    }

    public void setColValue(String colValue) {
        this.colValue = colValue;
    }
}
