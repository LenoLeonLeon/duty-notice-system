package com.example.duty.repo;

import com.example.duty.entity.NoticePin;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface NoticePinRepository extends JpaRepository<NoticePin, Long> {

    Optional<NoticePin> findByNoticeIdAndUserId(Long noticeId, Long userId);

    boolean existsByNoticeIdAndUserId(Long noticeId, Long userId);

    List<NoticePin> findByUserId(Long userId);

    List<NoticePin> findByUserIdAndNoticeIdIn(Long userId, List<Long> noticeIds);

    void deleteByNoticeId(Long noticeId);
}
