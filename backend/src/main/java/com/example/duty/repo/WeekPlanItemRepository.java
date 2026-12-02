package com.example.duty.repo;

import com.example.duty.entity.WeekPlanItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface WeekPlanItemRepository extends JpaRepository<WeekPlanItem, Long> {

    List<WeekPlanItem> findByPlanId(Long planId);

    Optional<WeekPlanItem> findByIdAndPlanId(Long id, Long planId);

    /** 各周的行数（列表页 itemCount 用），返回 [planId, count] */
    @Query("select i.planId, count(i) from WeekPlanItem i where i.planId in :planIds group by i.planId")
    List<Object[]> countByPlanIds(@Param("planIds") List<Long> planIds);

    @Modifying
    @Query("delete from WeekPlanItem i where i.planId = :planId")
    void deleteByPlanId(@Param("planId") Long planId);
}
