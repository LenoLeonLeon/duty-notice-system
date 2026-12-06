package com.example.duty.repo;

import com.example.duty.entity.NoticeUrge;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface NoticeUrgeRepository extends JpaRepository<NoticeUrge, Long> {

    /** 详情展示顺序：按创建时间倒序，同一秒内按 id 倒序保证稳定 */
    List<NoticeUrge> findByNoticeIdOrderByCreatedAtDescIdDesc(Long noticeId);

    /** 列表批量取催办：一页 N 条一次查完，避免 N+1；顺序同详情 */
    List<NoticeUrge> findByNoticeIdInOrderByCreatedAtDescIdDesc(Collection<Long> noticeIds);

    /** 通知被删除/清理时级联清催办（与 NoticeAnnotationRepository 同名同写法，不留孤儿行） */
    void deleteByNoticeId(Long noticeId);
}
