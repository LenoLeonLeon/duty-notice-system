package com.example.duty.repo;

import com.example.duty.entity.NoticeRecipient;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface NoticeRecipientRepository extends JpaRepository<NoticeRecipient, Long> {

    List<NoticeRecipient> findByNoticeIdOrderByOrgIdAsc(Long noticeId);

    List<NoticeRecipient> findByNoticeIdInOrderByOrgIdAsc(Iterable<Long> noticeIds);

    List<NoticeRecipient> findByOrgIdOrderByIdAsc(Long orgId);

    NoticeRecipient findByNoticeIdAndOrgId(Long noticeId, Long orgId);

    @Modifying
    @Transactional
    @Query("delete from NoticeRecipient r where r.noticeId = :noticeId")
    void deleteByNoticeId(@Param("noticeId") Long noticeId);

    @Query("select r from NoticeRecipient r where r.orgId = :orgId and r.status = :status")
    List<NoticeRecipient> findByOrgIdAndStatus(@Param("orgId") Long orgId, @Param("status") String status);
}
