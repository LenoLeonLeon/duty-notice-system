package com.example.duty.repo;

import com.example.duty.entity.WeekPlan;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface WeekPlanRepository extends JpaRepository<WeekPlan, Long> {

    List<WeekPlan> findByOwnerUserIdOrderByWeekStartDesc(Long ownerUserId);

    /** 按添加顺序倒序：刚新建的那一周排最上面，早的往下沉（用户 §25 要求） */
    List<WeekPlan> findByOwnerUserIdOrderByIdDesc(Long ownerUserId);

    /** 越权一律按「不存在」处理（§24.4：只能操作自己账号的周） */
    Optional<WeekPlan> findByIdAndOwnerUserId(Long id, Long ownerUserId);

    Optional<WeekPlan> findByOwnerUserIdAndWeekStart(Long ownerUserId, LocalDate weekStart);
}
