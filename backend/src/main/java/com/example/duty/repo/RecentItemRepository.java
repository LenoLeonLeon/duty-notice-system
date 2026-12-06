package com.example.duty.repo;

import com.example.duty.entity.RecentItem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 近期事项。所有查询都带 org_id：跨单位一律查不到（越权表现为 404）。
 */
public interface RecentItemRepository extends JpaRepository<RecentItem, Long> {

    /** 本单位条目，按日期倒序、同日 id 倒序 */
    List<RecentItem> findByOrgIdOrderByItemDateDescIdDesc(Long orgId);

    /** 定位条目必须同时带 orgId */
    Optional<RecentItem> findByIdAndOrgId(Long id, Long orgId);
}
