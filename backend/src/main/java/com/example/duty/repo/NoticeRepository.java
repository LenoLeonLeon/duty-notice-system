package com.example.duty.repo;

import com.example.duty.entity.Notice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public interface NoticeRepository extends JpaRepository<Notice, Long> {

    List<Notice> findByIdIn(Iterable<Long> ids);

    /** 回收站列表（增补 v2 §18.3）：按放入回收站时间倒序。 */
    @Query("select n from Notice n where n.deleted = true order by n.deletedAt desc, n.id desc")
    List<Notice> findRecycled();

    /** 自动清理候选：已删除且放入回收站时间早于 cutoff。 */
    @Query("select n from Notice n where n.deleted = true and n.deletedAt is not null and n.deletedAt < :cutoff")
    List<Notice> findRecycledBefore(@Param("cutoff") LocalDateTime cutoff);

    // ==================== 值班日记导出（增补 v2 §22.3） ====================
    // 三个章节的口径都在这里落地，deleted 一律排除（含历史 NULL 值）。

    /** 一、已完成工作：整条完成 + 完成时间落在区间内。 */
    @Query("select n from Notice n where n.complete = true "
            + "and n.completedAt >= :from and n.completedAt < :to "
            + "and (n.deleted = false or n.deleted is null) "
            + "order by n.completedAt desc, n.id desc")
    List<Notice> findCompletedBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /**
     * 二、待完成工作：<b>通知日期 = 基准日</b> 且未完成（增补 v2 §24.1，覆盖 §22.3 的 created_at 口径）。
     */
    @Query("select n from Notice n where (n.complete = false or n.complete is null) "
            + "and n.noticeDate = :day "
            + "and (n.deleted = false or n.deleted is null) "
            + "order by n.createdAt desc, n.id desc")
    List<Notice> findUnfinishedByNoticeDate(@Param("day") LocalDate day);

    /**
     * 三、长期工作：<b>通知日期早于基准日</b> 且未完成（增补 v2 §24.1，覆盖 §22.3 的 created_at 口径）。
     */
    @Query("select n from Notice n where (n.complete = false or n.complete is null) "
            + "and n.noticeDate < :day "
            + "and (n.deleted = false or n.deleted is null) "
            + "order by n.createdAt desc, n.id desc")
    List<Notice> findUnfinishedBeforeNoticeDate(@Param("day") LocalDate day);

    // ==================== 值班日记统计（增补 v2 §28.4） ====================
    // 口径与列表完全一致：排除软删除、PRIVATE 仅创建者可见、DEPT 只看接收单位含本单位的行；
    // orgId 传 0 表示不按接收单位过滤（中心/管理员视角）。

    /** 当日录入（notice_date = 当日）按业务口计数，返回 [category, count]。 */
    @Query(value = "select n.category, count(*) from notice n where coalesce(n.deleted, 0) = 0 "
            + "and (n.scope is null or n.scope <> 'PRIVATE' or n.creator_id = :viewerId) "
            + "and n.notice_date = :day "
            + "and (:orgId = 0 or exists (select 1 from notice_recipient r "
            + "     where r.notice_id = n.id and r.org_id = :orgId)) "
            + "group by n.category", nativeQuery = true)
    List<Object[]> countEnteredByCategory(@Param("day") LocalDate day,
                                          @Param("viewerId") Long viewerId,
                                          @Param("orgId") Long orgId);

    /**
     * 当日完成（complete=1 且 completed_at 落在 [from,to)）按业务口计数。
     * 返回 [category, completedToday(notice_date=当日), completedPrev(notice_date&lt;当日), total]。
     */
    @Query(value = "select n.category, "
            + "sum(case when n.notice_date = :day then 1 else 0 end), "
            + "sum(case when n.notice_date < :day then 1 else 0 end), "
            + "count(*) "
            + "from notice n where coalesce(n.deleted, 0) = 0 and n.complete = 1 "
            + "and n.completed_at >= :from and n.completed_at < :to "
            + "and (n.scope is null or n.scope <> 'PRIVATE' or n.creator_id = :viewerId) "
            + "and (:orgId = 0 or exists (select 1 from notice_recipient r "
            + "     where r.notice_id = n.id and r.org_id = :orgId)) "
            + "group by n.category", nativeQuery = true)
    List<Object[]> countCompletedByCategory(@Param("day") LocalDate day,
                                            @Param("from") LocalDateTime from,
                                            @Param("to") LocalDateTime to,
                                            @Param("viewerId") Long viewerId,
                                            @Param("orgId") Long orgId);

    // ==================== 完结率口径（增补 v2 §29.3） ====================
    // 截至基准日（含当日）的累计数，口径与上面的统计完全一致：排除软删除、PRIVATE 仅创建者可见、
    // DEPT 只看接收单位含本单位的行（orgId=0 表示不按接收单位过滤）。

    /** 累计接收：notice_date ≤ 基准日的通知条数。 */
    @Query(value = "select count(*) from notice n where coalesce(n.deleted, 0) = 0 "
            + "and (n.scope is null or n.scope <> 'PRIVATE' or n.creator_id = :viewerId) "
            + "and n.notice_date <= :day "
            + "and (:orgId = 0 or exists (select 1 from notice_recipient r "
            + "     where r.notice_id = n.id and r.org_id = :orgId))", nativeQuery = true)
    long countCumulativeEntered(@Param("day") LocalDate day,
                                @Param("viewerId") Long viewerId,
                                @Param("orgId") Long orgId);

    /**
     * 累计已完成：截至基准日结束（{@code completed_at < before}）已整条完成、且通知日期不晚于基准日的条数。
     * <p>加 {@code notice_date <= :day} 是为了保证它是「累计接收」的子集，完结率不会超过 100%。
     */
    @Query(value = "select count(*) from notice n where coalesce(n.deleted, 0) = 0 and n.complete = 1 "
            + "and n.completed_at is not null and n.completed_at < :before "
            + "and n.notice_date <= :day "
            + "and (n.scope is null or n.scope <> 'PRIVATE' or n.creator_id = :viewerId) "
            + "and (:orgId = 0 or exists (select 1 from notice_recipient r "
            + "     where r.notice_id = n.id and r.org_id = :orgId))", nativeQuery = true)
    long countCumulativeCompleted(@Param("day") LocalDate day,
                                  @Param("before") LocalDateTime before,
                                  @Param("viewerId") Long viewerId,
                                  @Param("orgId") Long orgId);
}
