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
import java.time.LocalTime;

/**
 * 经常性工作（增补 v2 §32.3）：周期性事项，到「约定时间 − 提前量」还没完成就置顶标黄。
 *
 * <p>「约定时间」由 {@code due_date + due_time} 组成；{@code period} 只在
 * {@code cycle=DAILY} 时有意义（上午/下午/晚上），未指定 due_time 时用 period 的默认时刻。
 * <p>提示判定完全由后端算（前端只渲染）：
 * {@code notifyAt = 约定时间 − 提前量}，{@code now >= notifyAt && !done} 即「提示中」。
 */
@Entity
@Table(name = "routine_task",
        indexes = @Index(name = "idx_routine_task_org", columnList = "org_id"))
public class RoutineTask {

    public static final String CYCLE_DAILY = "DAILY";
    public static final String CYCLE_WEEKLY = "WEEKLY";
    public static final String CYCLE_MONTHLY = "MONTHLY";
    public static final String CYCLE_QUARTERLY = "QUARTERLY";
    public static final String CYCLE_HALFYEARLY = "HALFYEARLY";
    public static final String CYCLE_YEARLY = "YEARLY";

    public static final String PERIOD_AM = "AM";
    public static final String PERIOD_PM = "PM";
    public static final String PERIOD_EVENING = "EVENING";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 接收单位（org.id）：部门/技术组看到发给本单位的；中心本部为中心自己的 org_id */
    @Column(name = "org_id", nullable = false)
    private Long orgId;

    @Column(name = "title", length = 200, nullable = false)
    private String title;

    @Column(name = "content", columnDefinition = "LONGTEXT")
    private String content;

    /** DAILY / WEEKLY / MONTHLY / QUARTERLY / HALFYEARLY / YEARLY */
    @Column(name = "cycle", length = 20, nullable = false)
    private String cycle;

    /** 仅 DAILY 用：AM / PM / EVENING */
    @Column(name = "period", length = 10)
    private String period;

    /** 约定日期 */
    @Column(name = "due_date", nullable = false)
    private LocalDate dueDate;

    /**
     * 周期规则（增补 v2 §48.2）：非 DAILY 周期用「规则 + 时分」表达约定时间，
     * DAILY 与存量旧数据为 null（此时退回 {@code due_date}）。
     *
     * <p>取值：WEEKLY {@code W1..W7}（周一..周日）、MONTHLY {@code M_START/M_MID/M_END}、
     * QUARTERLY {@code Q_START/Q_END}、HALFYEARLY {@code H_START/H_END}、
     * YEARLY {@code Y_START/Y_END}。
     */
    @Column(name = "due_rule", length = 16)
    private String dueRule;

    /** 约定时刻，与 due_date 组成「约定时间」 */
    @Column(name = "due_time")
    private LocalTime dueTime;

    /** 负责人账号 id（可不填，缺省=录入人） */
    @Column(name = "owner_user_id")
    private Long ownerUserId;

    @Column(name = "done", nullable = false, columnDefinition = "BIT(1) DEFAULT 0")
    private Boolean done = Boolean.FALSE;

    @Column(name = "done_at")
    private LocalDateTime doneAt;

    /**
     * 增补 v2 §49.2：本周期完成时间。非空即「本周期已完成」，提示消除，
     * 事项保留并自动指向下一周期；{@code done} 列不再置 1。
     */
    @Column(name = "last_done_at", columnDefinition = "datetime")
    private LocalDateTime lastDoneAt;

    /**
     * 增补 v2 §49.2：下次起算锚点。完成时写入「本次约定日期 + 1 天」，
     * 解析下一次约定日期时从 {@code max(today, next_from)} 起算。
     */
    @Column(name = "next_from")
    private LocalDate nextFrom;

    /** 增补 v2 §49.4：停用后不再提示（替代原「完成即结束」）；默认启用。 */
    @Column(name = "enabled", nullable = false, columnDefinition = "tinyint(1) DEFAULT 1")
    private Boolean enabled = Boolean.TRUE;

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

    public String getCycle() {
        return cycle;
    }

    public void setCycle(String cycle) {
        this.cycle = cycle;
    }

    public String getPeriod() {
        return period;
    }

    public void setPeriod(String period) {
        this.period = period;
    }

    public LocalDate getDueDate() {
        return dueDate;
    }

    public void setDueDate(LocalDate dueDate) {
        this.dueDate = dueDate;
    }

    public String getDueRule() {
        return dueRule;
    }

    public void setDueRule(String dueRule) {
        this.dueRule = dueRule;
    }

    public LocalTime getDueTime() {
        return dueTime;
    }

    public void setDueTime(LocalTime dueTime) {
        this.dueTime = dueTime;
    }

    public Long getOwnerUserId() {
        return ownerUserId;
    }

    public void setOwnerUserId(Long ownerUserId) {
        this.ownerUserId = ownerUserId;
    }

    public Boolean getDone() {
        return done;
    }

    public void setDone(Boolean done) {
        this.done = done;
    }

    public LocalDateTime getDoneAt() {
        return doneAt;
    }

    public void setDoneAt(LocalDateTime doneAt) {
        this.doneAt = doneAt;
    }

    public LocalDateTime getLastDoneAt() {
        return lastDoneAt;
    }

    public void setLastDoneAt(LocalDateTime lastDoneAt) {
        this.lastDoneAt = lastDoneAt;
    }

    public LocalDate getNextFrom() {
        return nextFrom;
    }

    public void setNextFrom(LocalDate nextFrom) {
        this.nextFrom = nextFrom;
    }

    public Boolean getEnabled() {
        return enabled;
    }

    public void setEnabled(Boolean enabled) {
        this.enabled = enabled;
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
