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
 * 主界面右侧个人记事本：一个账号一条记录，高频自动保存。
 * <p>content 必须 LONGTEXT，不加长度限制、不截断。
 */
@Entity
@Table(name = "notepad",
        uniqueConstraints = @UniqueConstraint(name = "uk_notepad_user_id", columnNames = "user_id"))
public class Notepad {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 账号 id，唯一：一个账号只有一条记事 */
    @Column(name = "user_id", nullable = false, unique = true)
    private Long userId;

    /** 记事内容，LONGTEXT，无长度限制 */
    @Column(name = "content", columnDefinition = "LONGTEXT")
    private String content;

    /** 最后保存时间 */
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

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
