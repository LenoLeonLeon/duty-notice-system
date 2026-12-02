package com.example.duty.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * 时间节点。节点完成是全局的（任一单位勾选即对所有人生效）。
 */
@Entity
@Table(name = "notice_node")
public class NoticeNode {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "notice_id", nullable = false)
    private Long noticeId;

    @Column(name = "node_time", nullable = false)
    private LocalDateTime nodeTime;

    @Column(name = "label", length = 100)
    private String label;

    @Column(name = "seq")
    private Integer seq;

    @Column(name = "done")
    private Boolean done = Boolean.FALSE;

    @Column(name = "done_at")
    private LocalDateTime doneAt;

    @Column(name = "done_by")
    private Long doneBy;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getNoticeId() {
        return noticeId;
    }

    public void setNoticeId(Long noticeId) {
        this.noticeId = noticeId;
    }

    public LocalDateTime getNodeTime() {
        return nodeTime;
    }

    public void setNodeTime(LocalDateTime nodeTime) {
        this.nodeTime = nodeTime;
    }

    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
    }

    public Integer getSeq() {
        return seq;
    }

    public void setSeq(Integer seq) {
        this.seq = seq;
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

    public Long getDoneBy() {
        return doneBy;
    }

    public void setDoneBy(Long doneBy) {
        this.doneBy = doneBy;
    }
}
