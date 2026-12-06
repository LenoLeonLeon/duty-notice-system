package com.example.duty.service;

import com.example.duty.common.AuthContext;
import com.example.duty.common.BizException;
import com.example.duty.common.ScopeService;
import com.example.duty.entity.Notice;
import com.example.duty.entity.NoticeNode;
import com.example.duty.entity.NoticeRecipient;
import com.example.duty.entity.Org;
import com.example.duty.repo.NoticeNodeRepository;
import com.example.duty.repo.NoticeRecipientRepository;
import com.example.duty.repo.NoticeRepository;
import com.example.duty.repo.OrgRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 通知态势聚合。
 *
 * <p><b>纯读</b>：不写任何表、不调 {@code triggerContentChanged}、不做 R3 归类重算
 * （列表的 {@code refreshWorkTypes} 会写库，这里刻意不调）。
 *
 * <p><b>口径来源</b>（不自创第二套）：
 * <ul>
 *   <li>可见性三条规则逐条照抄 {@code NoticeService#buildWhere}；只去掉列表专用的
 *       tab / keyword / workTypes 三个分支，明确不加 {@code complete} 过滤。</li>
 *   <li>逾期 = {@code !complete && 有效节点天差 < 0}，与 {@code NoticeService#toItem}
 *       的 {@code !complete && activeDiff != null && activeDiff < 0} 同一口径；
 *       有效节点与 {@code NoticeService#classify} 一致，天差复用
 *       {@code NoticeService#dateDiffDays}（自然日差，已过期为负）。</li>
 * </ul>
 *
 * <p><b>取数次数固定 5 次</b>：通知 id → 通知 → 节点（IN 批量）→ 接收行（IN 批量）→ 组织名，
 * 全部在内存聚合，不随通知条数增长（「不许 N+1」）。
 */
@Service
public class NoticeDashboardService {

    /** 下钻明细每项最多 20 条。 */
    private static final int ITEM_MAX = 20;
    /** 最紧迫 TOP5。 */
    private static final int URGENT_MAX = 5;
    /** byStatus 固定四条与固定顺序（：计数为 0 也要返回）。 */
    private static final List<String> STATUS_ORDER = List.of(
            NoticeRecipient.UNVIEWED, NoticeRecipient.VIEWED,
            NoticeRecipient.ACCEPTED, NoticeRecipient.DONE);
    private static final Map<String, String> STATUS_TEXT = Map.of(
            NoticeRecipient.UNVIEWED, "未查看",
            NoticeRecipient.VIEWED, "已查看",
            NoticeRecipient.ACCEPTED, "已受理",
            NoticeRecipient.DONE, "已完成");
    /** 存量行 category 为空的展示口径：与前端现有 `row.category || '未分类'` 一致。 */
    private static final String CATEGORY_BLANK = "未分类";
    /** byWorkType 固定顺序：先长期后短期（第 5 块是「长期 / 短期对比」）。 */
    private static final List<String> WORK_TYPE_ORDER = List.of("LONG", "SHORT");

    private final NoticeRepository noticeRepo;
    private final NoticeNodeRepository nodeRepo;
    private final NoticeRecipientRepository recRepo;
    private final OrgRepository orgRepo;
    private final ScopeService scope;
    private final EntityManager em;

    public NoticeDashboardService(NoticeRepository noticeRepo, NoticeNodeRepository nodeRepo,
                                 NoticeRecipientRepository recRepo, OrgRepository orgRepo,
                                 ScopeService scope, EntityManager em) {
        this.noticeRepo = noticeRepo;
        this.nodeRepo = nodeRepo;
        this.recRepo = recRepo;
        this.orgRepo = orgRepo;
        this.scope = scope;
        this.em = em;
    }

    /**
     * 态势总览：仅 GUEST。
     *
     * <p>范围与列表同源：中心级访客 = 全部；部门级/技术组访客 = 接收单位含本单位。
     * 未绑定单位的非中心级访客与列表同样拒绝（不能因为「orgId 为 null」就退化成全局可见）。
     */
    @Transactional(readOnly = true)
    public Map<String, Object> dashboard(AuthContext.CurrentUser u) {
        if (!u.isVisitor()) {
            throw new BizException(BizException.FORBIDDEN, "通知态势仅领导可用");
        }
        Long readOrgId = scope.readOrgId(u);
        boolean campLevel = scope.isCampLevel(u);
        if (!campLevel && readOrgId == null) {
            throw new BizException(BizException.FORBIDDEN, "当前账号未绑定单位，无法查看通知");
        }

        Map<Long, String> orgNames = orgNameMap();
        List<Row> rows = loadRows(readOrgId, u.userId());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("scope", scopeView(u, campLevel, orgNames));
        data.put("totals", totals(rows));
        data.put("byStatus", byStatus(rows));
        data.put("byCategory", byCategory(rows));
        data.put("byUnit", byUnit(rows, orgNames));
        data.put("byWorkType", byWorkType(rows));
        data.put("urgent", urgent(rows));
        return data;
    }

    // ==================== 取数（固定 5 次，无 N+1） ====================

    /**
     * 可见性 where：<b>逐条照抄</b> {@code NoticeService#buildWhere}。
     * <pre>
     * buildWhere                          | 这里
     * and coalesce(n.deleted, 0) = 0      | 同（含回收站排除）
     * and (n.scope is null or n.scope     | 同（PRIVATE 仅创建者可见）
     *      &lt;&gt; 'PRIVATE' or n.creator_id
     *      = :viewerId)
     * and exists (... r.org_id = :orgId)  | 同（readOrgId 非 null 才拼）
     * and n.complete = 0 / tab 分支       | 不拼（：含已整条完成的，不套 tab）
     * </pre>
     */
    private String visibilityWhere(Long readOrgId, Map<String, Object> params, Long viewerId) {
        StringBuilder sb = new StringBuilder(" where 1=1 ");
        sb.append(" and coalesce(n.deleted, 0) = 0 ");
        sb.append(" and (n.scope is null or n.scope <> 'PRIVATE' or n.creator_id = :viewerId) ");
        params.put("viewerId", viewerId == null ? -1L : viewerId);
        if (readOrgId != null) {
            sb.append(" and exists (select 1 from notice_recipient r where r.notice_id = n.id and r.org_id = :orgId) ");
            params.put("orgId", readOrgId);
        }
        return sb.toString();
    }

    /** 一次 SQL 取范围内全部通知 id（与 {@code NoticeService#queryIds} 同形）。 */
    private List<Long> queryIds(String where, Map<String, Object> params) {
        Query query = em.createNativeQuery("select n.id from notice n " + where);
        params.forEach(query::setParameter);
        @SuppressWarnings("unchecked")
        List<Object> raw = query.getResultList();
        List<Long> ids = new ArrayList<>(raw.size());
        for (Object row : raw) {
            ids.add(((Number) row).longValue());
        }
        return ids;
    }

    /**
     * 批量取通知、节点、接收行后按通知聚合。
     * <p>范围只决定「哪些通知」进入统计，<b>不裁剪接收行</b>：byStatus / byUnit / items 的
     * doneUnits / totalUnits 一律用范围内通知的全部 {@code notice_recipient}，
     * 与 {@code NoticeService#unitSummary}、详情页 {@code units} 同一份数据（已同步）。
     */
    private List<Row> loadRows(Long readOrgId, Long viewerId) {
        Map<String, Object> params = new HashMap<>();
        String where = visibilityWhere(readOrgId, params, viewerId);
        List<Long> ids = queryIds(where, params);
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<Long, Notice> noticeById = new HashMap<>();
        for (Notice n : noticeRepo.findByIdIn(ids)) {
            noticeById.put(n.getId(), n);
        }
        Map<Long, List<NoticeNode>> nodesByNotice = new HashMap<>();
        for (NoticeNode nd : nodeRepo.findByNoticeIdInOrderByNodeTimeAscIdAsc(ids)) {
            nodesByNotice.computeIfAbsent(nd.getNoticeId(), k -> new ArrayList<>()).add(nd);
        }
        Map<Long, List<NoticeRecipient>> recsByNotice = new HashMap<>();
        for (NoticeRecipient r : recRepo.findByNoticeIdInOrderByOrgIdAsc(ids)) {
            recsByNotice.computeIfAbsent(r.getNoticeId(), k -> new ArrayList<>()).add(r);
        }

        List<Row> rows = new ArrayList<>(ids.size());
        for (Long id : ids) {
            Notice n = noticeById.get(id);
            if (n == null) {
                continue;
            }
            List<NoticeRecipient> recs = recsByNotice.getOrDefault(id, List.of());
            LocalDateTime activeTime = activeNodeTime(nodesByNotice.get(id));
            boolean complete = Boolean.TRUE.equals(n.getComplete());
            Long days = activeTime == null ? null : dateDiffDays(activeTime);
            // 与 NoticeService#toItem 完全同形：!complete && activeDiff != null && activeDiff < 0
            boolean overdue = !complete && days != null && days < 0;
            int doneUnits = 0;
            for (NoticeRecipient r : recs) {
                if (NoticeRecipient.DONE.equals(r.getStatus())) {
                    doneUnits++;
                }
            }
            rows.add(new Row(n, complete, activeTime, overdue, days, doneUnits, recs.size(), recs));
        }
        return rows;
    }

    private Map<Long, String> orgNameMap() {
        Map<Long, String> map = new HashMap<>();
        for (Org o : orgRepo.findAll()) {
            map.put(o.getId(), o.getName());
        }
        return map;
    }

    // ==================== 口径（与 NoticeService 同源） ====================

    /**
     * 当前有效节点时间：与 {@code NoticeService#classify} 一致 ——
     * 升序节点里<b>第一个未完成</b>的节点；全部已完成则取最后一个节点；无节点为 null。
     * <p>逾期与剩余天数都用它，保证全局只有一套「当前节点」标准。
     */
    private static LocalDateTime activeNodeTime(List<NoticeNode> nodesAsc) {
        if (nodesAsc == null || nodesAsc.isEmpty()) {
            return null;
        }
        for (NoticeNode nd : nodesAsc) {
            if (!Boolean.TRUE.equals(nd.getDone())) {
                return nd.getNodeTime();
            }
        }
        return nodesAsc.get(nodesAsc.size() - 1).getNodeTime();
    }

    /**
     * 自然日差：「节点日期 - 今天」，已过期为负数。
     * <p>与 {@code NoticeService#dateDiffDays} 同一算法（按天、不按小时），不另立标准。
     */
    private static long dateDiffDays(LocalDateTime time) {
        return ChronoUnit.DAYS.between(LocalDate.now(), time.toLocalDate());
    }

    /** 0–1 小数，保留 3 位；分母为 0 返回 0。 */
    private static double rate(long done, long total) {
        if (total <= 0) {
            return 0;
        }
        return Math.round(done * 1000.0 / total) / 1000.0;
    }

    private static String categoryOf(Notice n) {
        String c = n.getCategory();
        return c == null || c.isBlank() ? CATEGORY_BLANK : c;
    }

    // ==================== 组装 ====================

    private Map<String, Object> scopeView(AuthContext.CurrentUser u, boolean campLevel,
                                          Map<Long, String> orgNames) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("orgId", u.orgId());
        m.put("orgName", u.orgId() == null ? null : orgNames.get(u.orgId()));
        m.put("campLevel", campLevel);
        return m;
    }

    private Map<String, Object> totals(List<Row> rows) {
        int complete = 0;
        int overdue = 0;
        for (Row r : rows) {
            if (r.complete()) {
                complete++;
            }
            if (r.overdue()) {
                overdue++;
            }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("notices", rows.size());
        m.put("complete", complete);
        m.put("open", rows.size() - complete);
        m.put("overdue", overdue);
        m.put("completeRate", rate(complete, rows.size()));
        return m;
    }

    /** 四条固定齐全、顺序固定。 */
    private List<Map<String, Object>> byStatus(List<Row> rows) {
        Map<String, Integer> counts = new HashMap<>();
        for (Row r : rows) {
            for (NoticeRecipient rec : r.recs()) {
                counts.merge(statusKey(rec), 1, Integer::sum);
            }
        }
        return statusCounts(counts);
    }

    /** 状态归一：存量行 status 为空按 UNVIEWED（与实体默认值一致）。 */
    private static String statusKey(NoticeRecipient rec) {
        return rec.getStatus() == null ? NoticeRecipient.UNVIEWED : rec.getStatus();
    }

    /**
     * 四状态计数视图：{@code byStatus} 与 {@code byUnit[].statuses} 共用这一份顺序与文案，
     * 计数为 0 也返回（：四条固定齐全，顺序 UNVIEWED→VIEWED→ACCEPTED→DONE）。
     */
    private static List<Map<String, Object>> statusCounts(Map<String, Integer> counts) {
        List<Map<String, Object>> out = new ArrayList<>(STATUS_ORDER.size());
        for (String status : STATUS_ORDER) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("status", status);
            m.put("text", STATUS_TEXT.get(status));
            m.put("count", counts.getOrDefault(status, 0));
            out.add(m);
        }
        return out;
    }

    private List<Map<String, Object>> byCategory(List<Row> rows) {
        Map<String, List<Row>> groups = new LinkedHashMap<>();
        for (Row r : rows) {
            groups.computeIfAbsent(categoryOf(r.n()), k -> new ArrayList<>()).add(r);
        }
        List<Map<String, Object>> out = new ArrayList<>(groups.size());
        for (Map.Entry<String, List<Row>> e : groups.entrySet()) {
            List<Row> group = e.getValue();
            int complete = 0;
            for (Row r : group) {
                if (r.complete()) {
                    complete++;
                }
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("category", e.getKey());
            m.put("notices", group.size());
            m.put("complete", complete);
            m.put("rate", rate(complete, group.size()));
            m.put("items", items(group));
            m.put("more", more(group.size()));
            out.add(m);
        }
        // 分组顺序稳定：条数多的在前，同数按名称
        out.sort((a, b) -> {
            int byCount = Integer.compare((Integer) b.get("notices"), (Integer) a.get("notices"));
            return byCount != 0 ? byCount : String.valueOf(a.get("category")).compareTo(String.valueOf(b.get("category")));
        });
        return out;
    }

    /**
     * 按接收单位分组（/ ）：{@code notices} = 该单位收到的通知数、
     * {@code done} = 该单位 DONE 的接收行数。
     * <p>③ 的四段堆叠条需要每单位四状态计数，故额外返回 {@code statuses}
     * （与 {@code byStatus} 同一套顺序/文案、同一份接收行）；
     * 一条通知对一个单位只落一行接收记录，因此 {@code statuses} 计数之和 == {@code notices}。
     */
    private List<Map<String, Object>> byUnit(List<Row> rows, Map<Long, String> orgNames) {
        Map<Long, List<Row>> groups = new LinkedHashMap<>();
        Map<Long, Integer> doneByOrg = new HashMap<>();
        Map<Long, Map<String, Integer>> statusByOrg = new HashMap<>();
        for (Row r : rows) {
            for (NoticeRecipient rec : r.recs()) {
                groups.computeIfAbsent(rec.getOrgId(), k -> new ArrayList<>()).add(r);
                statusByOrg.computeIfAbsent(rec.getOrgId(), k -> new HashMap<>())
                        .merge(statusKey(rec), 1, Integer::sum);
                if (NoticeRecipient.DONE.equals(rec.getStatus())) {
                    doneByOrg.merge(rec.getOrgId(), 1, Integer::sum);
                }
            }
        }
        List<Map<String, Object>> out = new ArrayList<>(groups.size());
        for (Map.Entry<Long, List<Row>> e : groups.entrySet()) {
            List<Row> group = e.getValue();
            int done = doneByOrg.getOrDefault(e.getKey(), 0);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("orgId", e.getKey());
            m.put("orgName", e.getKey() == null ? null : orgNames.get(e.getKey()));
            m.put("notices", group.size());
            m.put("done", done);
            m.put("rate", rate(done, group.size()));
            m.put("statuses", statusCounts(statusByOrg.getOrDefault(e.getKey(), Map.of())));
            m.put("items", items(group));
            m.put("more", more(group.size()));
            out.add(m);
        }
        out.sort((a, b) -> {
            int byCount = Integer.compare((Integer) b.get("notices"), (Integer) a.get("notices"));
            if (byCount != 0) {
                return byCount;
            }
            Object ao = a.get("orgId");
            Object bo = b.get("orgId");
            return Long.compare(ao == null ? Long.MAX_VALUE : ((Number) ao).longValue(),
                    bo == null ? Long.MAX_VALUE : ((Number) bo).longValue());
        });
        return out;
    }

    /** 按 work_type 分组；存量行 work_type 为空的不计入该块（不新造枚举值）。 */
    private List<Map<String, Object>> byWorkType(List<Row> rows) {
        Map<String, List<Row>> groups = new LinkedHashMap<>();
        for (Row r : rows) {
            String wt = r.n().getWorkType();
            if (wt == null || wt.isBlank()) {
                continue;
            }
            groups.computeIfAbsent(wt, k -> new ArrayList<>()).add(r);
        }
        List<String> order = new ArrayList<>(WORK_TYPE_ORDER);
        for (String wt : groups.keySet()) {
            if (!order.contains(wt)) {
                order.add(wt);
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (String wt : order) {
            List<Row> group = groups.get(wt);
            if (group == null) {
                continue;
            }
            int complete = 0;
            for (Row r : group) {
                if (r.complete()) {
                    complete++;
                }
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("workType", wt);
            m.put("notices", group.size());
            m.put("complete", complete);
            m.put("rate", rate(complete, group.size()));
            out.add(m);
        }
        return out;
    }

    /** 未完成通知按当前节点时间升序取前 5（无节点的排最后）。 */
    private List<Map<String, Object>> urgent(List<Row> rows) {
        List<Row> open = new ArrayList<>();
        for (Row r : rows) {
            if (!r.complete()) {
                open.add(r);
            }
        }
        open.sort(Comparator.comparing(Row::activeTime,
                        Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(r -> r.n().getId()));
        List<Map<String, Object>> out = new ArrayList<>(Math.min(URGENT_MAX, open.size()));
        for (Row r : open) {
            if (out.size() >= URGENT_MAX) {
                break;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("noticeId", r.n().getId());
            m.put("title", r.n().getTitle());
            m.put("category", categoryOf(r.n()));
            m.put("nodeTime", DateParser.format(r.activeTime()));
            m.put("overdue", r.overdue());
            m.put("daysLeft", r.days());
            out.add(m);
        }
        return out;
    }

    /** 下钻明细：未完成在前 → 当前节点时间升序（无节点在后）→ id 升序；最多 20 条。 */
    private List<Map<String, Object>> items(List<Row> group) {
        List<Row> sorted = new ArrayList<>(group);
        sorted.sort(Comparator.comparing(Row::complete)
                .thenComparing(Row::activeTime, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(r -> r.n().getId()));
        List<Map<String, Object>> out = new ArrayList<>(Math.min(ITEM_MAX, sorted.size()));
        for (Row r : sorted) {
            if (out.size() >= ITEM_MAX) {
                break;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("noticeId", r.n().getId());
            m.put("title", r.n().getTitle());
            m.put("complete", r.complete());
            m.put("overdue", r.overdue());
            m.put("doneUnits", r.doneUnits());
            m.put("totalUnits", r.totalUnits());
            out.add(m);
        }
        return out;
    }

    /** 超出 20 条时返回剩余条数，否则 0。 */
    private static int more(int total) {
        return total > ITEM_MAX ? total - ITEM_MAX : 0;
    }

    /** 一条通知的聚合视图（接收行为该通知的全部 notice_recipient，与范围内账号级别无关）。 */
    private record Row(Notice n, boolean complete, LocalDateTime activeTime, boolean overdue,
                       Long days, int doneUnits, int totalUnits, List<NoticeRecipient> recs) {
    }
}
