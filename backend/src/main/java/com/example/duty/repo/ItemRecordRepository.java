package com.example.duty.repo;

import com.example.duty.entity.ItemRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ItemRecordRepository extends JpaRepository<ItemRecord, Long> {

    /** 某账号的全部行，按行序升序（id 兜底，防止历史脏数据同序） */
    List<ItemRecord> findByUserIdOrderBySortNoAscIdAsc(Long userId);

    /** 定位行必须同时带 userId：越权访问直接查不到 */
    Optional<ItemRecord> findByIdAndUserId(Long id, Long userId);

    /** 末尾追加用：当前最大行序，没有行时返回 0 */
    @Query("select coalesce(max(r.sortNo), 0) from ItemRecord r where r.userId = :userId")
    Integer maxSortNo(@Param("userId") Long userId);
}
