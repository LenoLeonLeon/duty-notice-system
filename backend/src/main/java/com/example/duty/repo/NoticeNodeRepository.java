package com.example.duty.repo;

import com.example.duty.entity.NoticeNode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface NoticeNodeRepository extends JpaRepository<NoticeNode, Long> {

    List<NoticeNode> findByNoticeIdOrderByNodeTimeAscIdAsc(Long noticeId);

    List<NoticeNode> findByNoticeIdInOrderByNodeTimeAscIdAsc(Iterable<Long> noticeIds);

    @Modifying
    @Transactional
    @Query("delete from NoticeNode n where n.noticeId = :noticeId")
    void deleteByNoticeId(@Param("noticeId") Long noticeId);
}
