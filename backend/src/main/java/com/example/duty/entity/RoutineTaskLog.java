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
 * 经常性工作的完成记录（增补 v2 §49.3）：每次「完成本周期」写一条，列表可展开看最近 5 次。
 *
 * <p>{@code due_date} 记的是**本次完成的那个周期的约定日期**（不是完成当天），
 * 所以「11-11 完成、约定日期 11-18」在历史里读作「11-18 那次已做」。
 */
@Entity
@Table(name = "routine_task_log",
        indexes = @Index(name = "idx_routine_task_log_task_id", columnList = "task_id"))
public class RoutineTaskLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "task_id", nullable = false)
    private Long taskId;

    /** 本次完成对应的周期约定日期 */
    @Column(name = "due_date")
    private LocalDate dueDate;

    /** 完成时间 */
    @Column(name = "done_at")
    private LocalDateTime doneAt;

    /** 完成人账号名（当前登录账号） */
    @Column(name = "done_by", length = 100)
    private String doneBy;

    /** 完成时的事项标题快照（事后再改名，历史仍可读） */
    @Column(name = "title", length = 200)
    private String title;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTaskId() {
        return taskId;
    }

    public void setTaskId(Long taskId) {
        this.taskId = taskId;
    }

    public LocalDate getDueDate() {
        return dueDate;
    }

    public void setDueDate(LocalDate dueDate) {
        this.dueDate = dueDate;
    }

    public LocalDateTime getDoneAt() {
        return doneAt;
    }

    public void setDoneAt(LocalDateTime doneAt) {
        this.doneAt = doneAt;
    }

    public String getDoneBy() {
        return doneBy;
    }

    public void setDoneBy(String doneBy) {
        this.doneBy = doneBy;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }
}
