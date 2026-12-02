package com.example.duty.repo;

import com.example.duty.entity.RoutineTaskLog;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RoutineTaskLogRepository extends JpaRepository<RoutineTaskLog, Long> {

    /** 某条工作的最近完成记录（done_at 倒序） */
    List<RoutineTaskLog> findByTaskIdOrderByDoneAtDescIdDesc(Long taskId, Pageable pageable);

    void deleteByTaskId(Long taskId);
}
