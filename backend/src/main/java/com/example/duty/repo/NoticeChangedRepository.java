package com.example.duty.repo;

import com.example.duty.entity.NoticeChanged;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface NoticeChangedRepository extends JpaRepository<NoticeChanged, Long> {

    boolean existsByNoticeIdAndUserId(Long noticeId, Long userId);

    List<NoticeChanged> findByNoticeIdOrderByUserIdAsc(Long noticeId);

    /** 列表一页一次批量取（不做 N+1）：当前账号在这一页通知里的「有改动」行。 */
    List<NoticeChanged> findByUserIdAndNoticeIdIn(Long userId, Iterable<Long> noticeIds);

    /** 打开详情时清掉当前账号自己的那一行（其他账号的互不影响）。 */
    @Modifying
    @Transactional
    @Query("delete from NoticeChanged c where c.noticeId = :noticeId and c.userId = :userId")
    int deleteByNoticeIdAndUserId(@Param("noticeId") Long noticeId, @Param("userId") Long userId);

    @Modifying
    @Transactional
    @Query("delete from NoticeChanged c where c.noticeId = :noticeId")
    void deleteByNoticeId(@Param("noticeId") Long noticeId);
}
