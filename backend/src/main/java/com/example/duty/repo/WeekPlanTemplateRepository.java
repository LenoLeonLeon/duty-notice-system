package com.example.duty.repo;

import com.example.duty.entity.WeekPlanTemplate;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface WeekPlanTemplateRepository extends JpaRepository<WeekPlanTemplate, Long> {

    /** 一个单位最多一条模板（：org_id 唯一）；查不到时由 service 自动建空模板 */
    Optional<WeekPlanTemplate> findByOrgId(Long orgId);
}
