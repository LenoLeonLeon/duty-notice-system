package com.example.duty.repo;

import com.example.duty.entity.WeekPlanTemplateItem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface WeekPlanTemplateItemRepository extends JpaRepository<WeekPlanTemplateItem, Long> {

    List<WeekPlanTemplateItem> findByTemplateId(Long templateId);

    /** 越权一律按「不存在」处理：条目必须属于本单位模板 */
    Optional<WeekPlanTemplateItem> findByIdAndTemplateId(Long id, Long templateId);
}
