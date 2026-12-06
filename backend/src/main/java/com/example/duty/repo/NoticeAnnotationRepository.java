package com.example.duty.repo;

import com.example.duty.entity.NoticeAnnotation;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface NoticeAnnotationRepository extends JpaRepository<NoticeAnnotation, Long> {

    /** 详情展示顺序：按更新时间升序，与备注一致 */
    List<NoticeAnnotation> findByNoticeIdOrderByUpdatedAtAscIdAsc(Long noticeId);

    /** 一个账号对一条通知只有一条批示（唯一约束），再写覆盖这一条 */
    Optional<NoticeAnnotation> findByNoticeIdAndUserId(Long noticeId, Long userId);

    /** 通知被删除/清理时级联清批示（与 NoticeRemarkRepository 同名同写法，无孤儿行） */
    void deleteByNoticeId(Long noticeId);
}
