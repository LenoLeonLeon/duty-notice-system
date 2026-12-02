package com.example.duty.repo;

import com.example.duty.entity.NoticeReminder;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface NoticeReminderRepository extends JpaRepository<NoticeReminder, Long> {

    Optional<NoticeReminder> findByNoticeIdAndUserId(Long noticeId, Long userId);

    /** 到点且未推送过（§25.5） */
    List<NoticeReminder> findByUserIdAndFiredFalseAndRemindAtLessThanEqual(Long userId, LocalDateTime now);

    void deleteByNoticeId(Long noticeId);
}
