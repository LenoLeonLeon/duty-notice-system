package com.example.duty.repo;

import com.example.duty.entity.BackupRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

public interface BackupRecordRepository extends JpaRepository<BackupRecord, Long> {

    List<BackupRecord> findAllByOrderByIdDesc();

    List<BackupRecord> findTop30ByOrderByIdDesc();

    /**
     * 某月记录：优先用 period 列，
     * 旧记录 period 为 null 时按 started_at 落在该月内推导，不回填。
     */
    @Query("select r from BackupRecord r where r.period = :period"
            + " or (r.period is null and r.startedAt >= :from and r.startedAt < :to)"
            + " order by r.id desc")
    List<BackupRecord> findByPeriodOrStartedAt(@Param("period") String period,
                                               @Param("from") LocalDateTime from,
                                               @Param("to") LocalDateTime to);

    /** 删除某月记录（DELETE /api/backups/months/{period} 用）。 */
    @Modifying
    @Transactional
    @Query("delete from BackupRecord r where r.period = :period")
    int deleteByPeriod(@Param("period") String period);
}
