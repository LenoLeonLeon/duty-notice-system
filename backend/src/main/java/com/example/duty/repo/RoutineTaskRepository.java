package com.example.duty.repo;

import com.example.duty.entity.RoutineTask;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface RoutineTaskRepository extends JpaRepository<RoutineTask, Long> {

    List<RoutineTask> findAllByOrderByIdAsc();

    /** 部门/技术组只看发给本单位的 */
    List<RoutineTask> findByOrgIdInOrderByIdAsc(Collection<Long> orgIds);
}
