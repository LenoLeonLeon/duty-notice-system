package com.example.duty.repo;

import com.example.duty.entity.NoticeRemark;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface NoticeRemarkRepository extends JpaRepository<NoticeRemark, Long> {

    /** 详情展示顺序：按更新时间升序（§25.2） */
    List<NoticeRemark> findByNoticeIdOrderByUpdatedAtAscIdAsc(Long noticeId);

    /** 列表批量取备注（§27.4）：一页 N 条一次查完，避免 N+1；顺序同详情（更新时间升序） */
    List<NoticeRemark> findByNoticeIdInOrderByUpdatedAtAscIdAsc(java.util.Collection<Long> noticeIds);

    Optional<NoticeRemark> findByNoticeIdAndUserId(Long noticeId, Long userId);

    void deleteByNoticeId(Long noticeId);
}
