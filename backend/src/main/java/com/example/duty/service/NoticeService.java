package com.example.duty.service;

import com.example.duty.common.AuthContext;
import com.example.duty.common.BizException;
import com.example.duty.common.Json;
import com.example.duty.common.ScopeService;
import com.example.duty.entity.BackupRecord;
import com.example.duty.entity.Notice;
import com.example.duty.entity.NoticeChanged;
import com.example.duty.entity.NoticeNode;
import com.example.duty.entity.NoticePin;
import com.example.duty.entity.NoticeRecipient;
import com.example.duty.entity.NoticeRemark;
import com.example.duty.entity.NoticeReminder;
import com.example.duty.entity.Org;
import com.example.duty.entity.SysUser;
import com.example.duty.repo.NoticeChangedRepository;
import com.example.duty.repo.NoticeNodeRepository;
import com.example.duty.repo.NoticePinRepository;
import com.example.duty.repo.NoticeRecipientRepository;
import com.example.duty.repo.NoticeRemarkRepository;
import com.example.duty.repo.NoticeReminderRepository;
import com.example.duty.repo.NoticeRepository;
import com.example.duty.repo.OrgRepository;
import com.example.duty.repo.SysUserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 通知业务：四态流转(R1)、完成级联(R2)、归类重算(R3)、标红(R4)、Tab 口径(R5)、
 * 类型筛选(R6)、清理(R7)。
 */
@Service
public class NoticeService {

    private static final Logger log = LoggerFactory.getLogger(NoticeService.class);

    private static final Set<String> CATEGORIES = Set.of("安全生产", "宣传文化", "物资保障", "其他");
    /** 增补 v2 §34.2 第 6 条：列表 size 上限 100 */
    private static final int PAGE_SIZE_MAX = 100;

    private static final Map<String, String> STATUS_TEXT = Map.of(
            NoticeRecipient.UNVIEWED, "未查看",
            NoticeRecipient.VIEWED, "已查看",
            NoticeRecipient.ACCEPTED, "已受理",
            NoticeRecipient.DONE, "已完成");

    private final NoticeRepository noticeRepo;
    private final NoticeNodeRepository nodeRepo;
    private final NoticeRecipientRepository recRepo;
    private final OrgRepository orgRepo;
    private final SysUserRepository userRepo;
    private final NoticeRemarkRepository remarkRepo;
    private final NoticePinRepository pinRepo;
    private final NoticeReminderRepository reminderRepo;
    /** 增补 v2 §32.4：「有改动」标记 */
    private final NoticeChangedRepository changedRepo;
    private final BackupService backupService;
    private final LogService logService;
    /** 增补 v2 §33.1：访客可见范围按 org_id 推导 */
    private final ScopeService scope;
    private final EntityManager em;
    /** 批量逐条独立事务（增补 v2 §19.3）：某条失败只回滚它自己 */
    private final TransactionTemplate batchTx;

    /** R3 长期/短期阈值（天），可配置 */
    @Value("${app.notice.long-threshold-days:3}")
    private int longThresholdDays;

    /** 回收站保留天数（增补 v2 §18.3），超期由定时任务物理删除 */
    @Value("${app.notice.recycle-retain-days:3}")
    private int recycleRetainDays;

    public NoticeService(NoticeRepository noticeRepo, NoticeNodeRepository nodeRepo,
                         NoticeRecipientRepository recRepo, OrgRepository orgRepo,
                         SysUserRepository userRepo, NoticeRemarkRepository remarkRepo,
                         NoticePinRepository pinRepo, NoticeReminderRepository reminderRepo,
                         NoticeChangedRepository changedRepo, BackupService backupService,
                         LogService logService, ScopeService scope, EntityManager em,
                         PlatformTransactionManager txManager) {
        this.noticeRepo = noticeRepo;
        this.nodeRepo = nodeRepo;
        this.recRepo = recRepo;
        this.orgRepo = orgRepo;
        this.userRepo = userRepo;
        this.remarkRepo = remarkRepo;
        this.pinRepo = pinRepo;
        this.reminderRepo = reminderRepo;
        this.changedRepo = changedRepo;
        this.backupService = backupService;
        this.logService = logService;
        this.scope = scope;
        this.em = em;
        this.batchTx = new TransactionTemplate(txManager);
        this.batchTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // ==================== 查询参数 ====================

    /** 列表查询参数（对应契约 §6 GET /api/notices 的 query）。 */
    public record ListQuery(String tab, List<String> workTypes, String view, String sort,
                            String order, String keyword, int page, int size) {
    }

    // ==================== 列表 ====================

    @Transactional
    public Map<String, Object> list(ListQuery q, AuthContext.CurrentUser u) {
        String tab = normalizeTab(q.tab());
        String sort = "nodeTime".equalsIgnoreCase(q.sort()) ? "nodeTime" : "createdAt";
        String order = "asc".equalsIgnoreCase(q.order()) ? "asc" : "desc";
        int page = Math.max(1, q.page());
        // 增补 v2 §34.2 第 6 条：分页上限 100，防一次拉全表
        int size = Math.min(PAGE_SIZE_MAX, Math.max(1, q.size()));
        // 增补 v2 §33.1：部门与「部门级访客」都只看接收单位含本单位的通知；中心级（含中心级访客）不限
        Long unitOrgId = scope.readOrgId(u);
        if (!scope.isHqLevel(u) && unitOrgId == null) {
            throw new BizException(BizException.FORBIDDEN, "当前账号未绑定单位，无法查看通知");
        }
        List<String> workTypes = q.workTypes() == null ? List.of() : q.workTypes().stream()
                .filter(t -> "LONG".equals(t) || "SHORT".equals(t)).distinct().toList();

        // 1) 基础条件（Tab + 关键字 + 可见范围）
        Map<String, Object> baseParams = new HashMap<>();
        String baseWhere = buildWhere(tab, q.keyword(), unitOrgId, null, baseParams, u.userId());

        // 2) 读取时重算归类（R3），保证 workTypes 过滤与展示一致
        List<Long> scopeIds = queryIds(baseWhere, baseParams);
        refreshWorkTypes(scopeIds);

        // 3) 部门：本单位未查看 → 已查看（R1，同一请求内完成）
        //    增补 v2 §33.2：访客只读，部门级访客读列表时**不**动 recipient（否则会替本单位账号改状态）
        if (unitOrgId != null && !u.isVisitor()) {
            markViewed(unitOrgId, baseWhere, baseParams);
        }

        // 4) 带类型筛选的总数与当前页 id（排序在 SQL 层完成，跨页一致）
        Map<String, Object> params = new HashMap<>(baseParams);
        String where = buildWhere(tab, q.keyword(), unitOrgId, workTypes, params, u.userId());
        long total = count(where, params);
        String orderBy = buildOrder(sort, order, unitOrgId != null);
        List<Long> pageIds = queryPageIds(where, params, orderBy, size, (page - 1) * size,
                unitOrgId, u.userId());

        // 5) 组装
        Map<Long, String> orgNames = orgNameMap();
        Map<Long, Notice> noticeById = new HashMap<>();
        for (Notice n : noticeRepo.findByIdIn(pageIds)) {
            noticeById.put(n.getId(), n);
        }
        Map<Long, List<NoticeNode>> nodesByNotice = groupNodes(pageIds);
        Map<Long, List<NoticeRecipient>> recsByNotice = groupRecipients(pageIds);
        // §27.4：备注一页一次批量查（不 N+1）
        Map<Long, List<NoticeRemark>> remarksByNotice = groupRemarks(pageIds);
        Set<Long> pinnedIds = pinnedNoticeIds(u.userId(), pageIds);
        // §32.4：本页哪些通知对当前账号「有改动」（打开过详情即清掉，不会在这里出现）
        Set<Long> changedIds = changedNoticeIds(u.userId(), pageIds);

        boolean withContent = "full".equalsIgnoreCase(q.view());
        List<Map<String, Object>> items = new ArrayList<>();
        List<NoticeRecipient> toClear = new ArrayList<>();
        int seq = (page - 1) * size + 1;
        for (Long id : pageIds) {
            Notice n = noticeById.get(id);
            if (n == null) {
                continue;
            }
            List<NoticeNode> nodes = nodesByNotice.getOrDefault(id, List.of());
            List<NoticeRecipient> recs = recsByNotice.getOrDefault(id, List.of());
            boolean highlight = false;
            if (unitOrgId != null && !u.isVisitor()) {
                for (NoticeRecipient r : recs) {
                    if (Objects.equals(r.getOrgId(), unitOrgId) && Boolean.TRUE.equals(r.getRemindFlag())) {
                        highlight = true;
                        r.setRemindFlag(Boolean.FALSE);
                        toClear.add(r);
                    }
                }
            }
            Map<String, Object> item = toItem(n, nodes, recs, orgNames, seq++, withContent, highlight);
            item.put("remarks", remarkViews(remarksByNotice.getOrDefault(id, List.of())));
            item.put("pinned", pinnedIds.contains(id));
            item.put("hasChanged", changedIds.contains(id));
            items.add(item);
        }
        if (!toClear.isEmpty()) {
            recRepo.saveAll(toClear);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("total", total);
        data.put("items", items);
        data.put("page", page);
        data.put("size", size);
        data.put("tab", tab);
        return data;
    }

    /** 详情（GET 接口）：真正打开详情时才清归类变化提示。 */
    @Transactional
    public Map<String, Object> detail(Long id, AuthContext.CurrentUser u) {
        return detailView(id, u, true);
    }

    /**
     * 详情组装。
     * @param clearTypeChanged 只有用户真正打开详情/点“知道了”才清零 work_type_changed；
     *                         动作类接口（勾节点、受理、完成等）返回详情时不能清，否则提示永远看不到。
     */
    private Map<String, Object> detailView(Long id, AuthContext.CurrentUser u, boolean clearTypeChanged) {
        Notice n = mustGetActive(id);
        assertVisible(n, u);
        List<NoticeNode> nodes = nodeRepo.findByNoticeIdOrderByNodeTimeAscIdAsc(id);
        if (applyWorkType(n, classify(nodes))) {
            n.setUpdatedAt(LocalDateTime.now());
            noticeRepo.save(n);
        }
        // 打开详情后清归类变化提示
        if (clearTypeChanged && Boolean.TRUE.equals(n.getWorkTypeChanged())) {
            n.setWorkTypeChanged(Boolean.FALSE);
            noticeRepo.save(n);
        }
        // §32.4：打开详情清除当前账号在这个通知上的「有改动」标记（各账号独立）
        boolean hasChanged = changedRepo.existsByNoticeIdAndUserId(id, u.userId());
        if (clearTypeChanged && hasChanged) {
            changedRepo.deleteByNoticeIdAndUserId(id, u.userId());
            hasChanged = false;
        }
        List<NoticeRecipient> recs = recRepo.findByNoticeIdOrderByOrgIdAsc(id);
        Map<String, Object> m = toItem(n, nodes, recs, orgNameMap(), 1, true, false);
        m.put("canEdit", u.isHq());
        m.put("canRemind", u.isHq());
        m.put("canComplete", u.isHq() && !Boolean.TRUE.equals(n.getComplete()));
        // 增补 v2 §25.2 / §25.4：备注（所有人可见）与本人置顶状态
        m.put("remarks", remarkViews(id));
        m.put("pinned", pinRepo.existsByNoticeIdAndUserId(id, u.userId()));
        m.put("scope", n.getScope() == null ? Notice.SCOPE_SHARED : n.getScope());
        // §25.5：本人对该通知设置的提醒时间（刷新后仍要能显示）
        NoticeReminder myReminder = reminderRepo.findByNoticeIdAndUserId(id, u.userId()).orElse(null);
        String remindAtText = null;
        if (myReminder != null && myReminder.getRemindAt() != null) {
            remindAtText = myReminder.getRemindAt().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        }
        m.put("remindAt", remindAtText);
        m.put("reminderAt", remindAtText);
        m.put("hasChanged", hasChanged);
        return m;
    }

    /** 备注列表（§25.2）：按更新时间升序，每条带 userId / orgName / displayName / content。 */
    private List<Map<String, Object>> remarkViews(Long noticeId) {
        return remarkViews(remarkRepo.findByNoticeIdOrderByUpdatedAtAscIdAsc(noticeId));
    }

    /** 已取到的备注行 → 视图（§27.4 列表复用，避免为每条通知再查一次）。 */
    private List<Map<String, Object>> remarkViews(List<NoticeRemark> rows) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (NoticeRemark r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("userId", r.getUserId());
            m.put("orgName", r.getOrgName());
            m.put("displayName", r.getDisplayName());
            m.put("content", r.getContent());
            out.add(m);
        }
        return out;
    }

    // ==================== 录入 / 编辑 / 删除 ====================

    @Transactional
    public Map<String, Object> create(Map<String, Object> body, AuthContext.CurrentUser u) {
        Notice n = new Notice();
        applyFields(n, body);
        n.setCreatorId(u.userId());
        n.setCreatedAt(LocalDateTime.now());
        n.setUpdatedAt(n.getCreatedAt());
        n.setComplete(Boolean.FALSE);
        n.setWorkTypeChanged(Boolean.FALSE);
        // 增补 v2 §25.7：部门/技术组录入强制 PRIVATE 且接收单位固定为自己单位；
        // 中心/管理员保持现有行为（SHARED，按接收单位可见）。
        List<Long> orgIds;
        if (u.isUnit()) {
            if (u.orgId() == null) {
                throw new BizException(BizException.FORBIDDEN, "当前账号未绑定单位，无法录入通知");
            }
            n.setScope(Notice.SCOPE_PRIVATE);
            orgIds = List.of(u.orgId());
        } else {
            n.setScope(Notice.SCOPE_SHARED);
            orgIds = readOrgIds(body);
        }
        noticeRepo.save(n);

        saveNodes(n.getId(), readNodes(body));
        saveRecipients(n.getId(), orgIds);

        List<NoticeNode> nodes = nodeRepo.findByNoticeIdOrderByNodeTimeAscIdAsc(n.getId());
        applyWorkType(n, classify(nodes));
        noticeRepo.save(n);

        logService.write(u.userId(), u.username(), "CREATE_NOTICE", "#" + n.getId(), n.getTitle());
        log.info("录入通知 #{} 「{}」scope={} 节点 {} 个 接收单位 {} 个",
                n.getId(), n.getTitle(), n.getScope(), nodes.size(), orgIds.size());
        return detailView(n.getId(), u, false);
    }

    @Transactional
    public Map<String, Object> update(Long id, Map<String, Object> body, AuthContext.CurrentUser u) {
        Notice n = mustGetActive(id);
        applyFields(n, body);
        n.setUpdatedAt(LocalDateTime.now());
        saveNodes(id, readNodes(body));
        if (body != null && body.containsKey("recipientOrgIds")) {
            saveRecipients(id, readOrgIds(body));
        }
        List<NoticeNode> nodes = nodeRepo.findByNoticeIdOrderByNodeTimeAscIdAsc(id);
        applyWorkType(n, classify(nodes));
        noticeRepo.save(n);
        // §36.1：编辑保存 = 与写备注同一套触发（不做字段 diff，无改动也触发）
        triggerContentChanged(n, u.userId());
        logService.write(u.userId(), u.username(), "UPDATE_NOTICE", "#" + id, n.getTitle());
        return detailView(id, u, false);
    }

    @Transactional
    public void delete(Long id, AuthContext.CurrentUser u) {
        Notice n = mustGetActive(id);
        LocalDateTime now = LocalDateTime.now();
        // 增补 v2 §18.3：不再物理删除，放入回收站（保留 recycleRetainDays 天后自动清除）
        n.setDeleted(Boolean.TRUE);
        n.setDeletedAt(now);
        n.setDeletedBy(u.userId());
        n.setUpdatedAt(now);
        noticeRepo.save(n);
        logService.write(u.userId(), u.username(), "DELETE_NOTICE", "#" + id,
                "「" + n.getTitle() + "」放入回收站，保留 " + recycleRetainDays + " 天后自动清除");
        log.info("通知 #{}「{}」放入回收站，{} 天后自动清除", id, n.getTitle(), recycleRetainDays);
    }

    // ==================== 回收站（增补 v2 §18.3） ====================

    /** 回收站列表：按放入时间倒序，仅 HQ/ADMIN；PRIVATE 通知不进中心级视图（§25.7）。 */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> recycle() {
        List<Notice> rows = noticeRepo.findRecycled().stream()
                .filter(n -> !n.isPrivateScope())
                .toList();
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, Integer> nodeCount = new HashMap<>();
        for (NoticeNode node : nodeRepo.findAll()) {
            nodeCount.merge(node.getNoticeId(), 1, Integer::sum);
        }
        Map<Long, String> userNames = userNameMap();
        List<Map<String, Object>> out = new ArrayList<>(rows.size());
        for (Notice n : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", n.getId());
            m.put("title", n.getTitle());
            m.put("category", n.getCategory());
            m.put("nodeCount", nodeCount.getOrDefault(n.getId(), 0));
            m.put("deletedAt", DateParser.format(n.getDeletedAt()));
            m.put("deletedByName", n.getDeletedBy() == null ? null : userNames.get(n.getDeletedBy()));
            out.add(m);
        }
        return out;
    }

    /** 回收站一键清理：立即执行一次自动清理（让清理逻辑可被验证）。 */
    @Transactional
    public Map<String, Object> cleanupRecycle(AuthContext.CurrentUser u) {
        return cleanupExpired(u.userId(), u.username());
    }

    /**
     * 自动清理：物理删除 deleted=1 且 deleted_at < now - retainDays 的通知及其节点/接收记录。
     * 定时任务与手动接口共用同一份逻辑。
     */
    @Transactional
    public Map<String, Object> cleanupExpired(Long userId, String username) {
        LocalDateTime cutoff = LocalDateTime.now().minusDays(Math.max(0, recycleRetainDays));
        List<Notice> expired = noticeRepo.findRecycledBefore(cutoff);
        List<Long> ids = new ArrayList<>();
        for (Notice n : expired) {
            nodeRepo.deleteByNoticeId(n.getId());
            recRepo.deleteByNoticeId(n.getId());
            remarkRepo.deleteByNoticeId(n.getId());
            pinRepo.deleteByNoticeId(n.getId());
            reminderRepo.deleteByNoticeId(n.getId());
            noticeRepo.delete(n);
            ids.add(n.getId());
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("deleted", ids.size());
        data.put("notices", ids);
        data.put("retainDays", recycleRetainDays);
        data.put("cutoff", DateParser.format(cutoff));
        if (!ids.isEmpty()) {
            logService.write(userId, username, "RECYCLE_CLEANUP", "retainDays=" + recycleRetainDays,
                    "自动清除 " + ids.size() + " 条回收站通知：" + ids);
            log.info("回收站自动清理：保留 {} 天，截止 {}，物理删除 {} 条 {}", recycleRetainDays, cutoff,
                    ids.size(), ids);
        } else {
            log.info("回收站自动清理：保留 {} 天，截止 {}，无超期通知", recycleRetainDays, cutoff);
        }
        return data;
    }

    /** 从回收站恢复。 */
    @Transactional
    public Map<String, Object> restore(Long id, AuthContext.CurrentUser u) {
        Notice n = noticeRepo.findById(id)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "通知不存在：" + id));
        if (!n.isRecycled()) {
            throw new BizException(BizException.CONFLICT, "该通知不在回收站，无需恢复");
        }
        n.setDeleted(Boolean.FALSE);
        n.setDeletedAt(null);
        n.setDeletedBy(null);
        n.setUpdatedAt(LocalDateTime.now());
        noticeRepo.save(n);
        logService.write(u.userId(), u.username(), "RESTORE_NOTICE", "#" + id, "从回收站恢复「" + n.getTitle() + "」");
        log.info("通知 #{}「{}」从回收站恢复", id, n.getTitle());
        return detailView(id, u, false);
    }

    /** 彻底删除：仅回收站里的通知，级联删节点与接收记录。 */
    @Transactional
    public Map<String, Object> purgeOne(Long id, AuthContext.CurrentUser u) {
        Notice n = noticeRepo.findById(id)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "通知不存在：" + id));
        if (!n.isRecycled()) {
            throw new BizException(BizException.CONFLICT, "该通知不在回收站，请先删除再彻底删除");
        }
        nodeRepo.deleteByNoticeId(id);
        recRepo.deleteByNoticeId(id);
        remarkRepo.deleteByNoticeId(id);
        pinRepo.deleteByNoticeId(id);
        reminderRepo.deleteByNoticeId(id);
        // §32.4：物理删除时一并清掉「有改动」标记，不留孤儿行
        changedRepo.deleteByNoticeId(id);
        noticeRepo.delete(n);
        logService.write(u.userId(), u.username(), "PURGE_NOTICE", "#" + id,
                "彻底删除「" + n.getTitle() + "」");
        log.info("通知 #{}「{}」已彻底删除（含节点与接收记录）", id, n.getTitle());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", id);
        data.put("purged", true);
        return data;
    }

    // ==================== 提醒 ====================

    @Transactional
    public Map<String, Object> remind(Long id, List<Long> orgIds, AuthContext.CurrentUser u) {
        Notice n = mustGetActive(id);
        List<NoticeRecipient> recs = recRepo.findByNoticeIdOrderByOrgIdAsc(id);
        if (recs.isEmpty()) {
            throw new BizException(BizException.CONFLICT, "该通知没有接收单位，无法提醒");
        }
        Set<Long> all = new LinkedHashSet<>();
        recs.forEach(r -> all.add(r.getOrgId()));
        Set<Long> targets = (orgIds == null || orgIds.isEmpty()) ? all : new LinkedHashSet<>(orgIds);
        targets.retainAll(all);

        LocalDateTime now = LocalDateTime.now();
        int count = 0;
        List<NoticeRecipient> save = new ArrayList<>();
        for (NoticeRecipient r : recs) {
            if (!targets.contains(r.getOrgId()) || NoticeRecipient.DONE.equals(r.getStatus())) {
                continue;
            }
            r.setRemindFlag(Boolean.TRUE);
            r.setRemindedAt(now);
            save.add(r);
            count++;
        }
        if (count == 0) {
            throw new BizException(BizException.CONFLICT, "所选单位均已完成，无需提醒");
        }
        recRepo.saveAll(save);
        logService.write(u.userId(), u.username(), "REMIND", "#" + id, "提醒单位 " + targets);
        log.info("通知 #{} 提醒 {} 个单位：{}", id, count, targets);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reminded", count);
        data.put("orgIds", new ArrayList<>(targets));
        data.put("noticeId", n.getId());
        return data;
    }

    // ==================== 整条完成 / 撤回（R2） ====================

    @Transactional
    public Map<String, Object> complete(Long id, AuthContext.CurrentUser u) {
        Notice n = mustGetActive(id);
        LocalDateTime now = LocalDateTime.now();
        n.setComplete(Boolean.TRUE);
        n.setCompletedAt(now);
        n.setCompletedBy(u.userId());
        n.setUpdatedAt(now);
        noticeRepo.save(n);

        List<NoticeNode> nodes = nodeRepo.findByNoticeIdOrderByNodeTimeAscIdAsc(id);
        for (NoticeNode node : nodes) {
            if (!Boolean.TRUE.equals(node.getDone())) {
                node.setDone(Boolean.TRUE);
                node.setDoneAt(now);
                node.setDoneBy(u.userId());
            }
        }
        nodeRepo.saveAll(nodes);

        List<NoticeRecipient> recs = recRepo.findByNoticeIdOrderByOrgIdAsc(id);
        for (NoticeRecipient r : recs) {
            r.setStatus(NoticeRecipient.DONE);
            r.setCompletedAt(now);
            if (r.getViewedAt() == null) {
                r.setViewedAt(now);
            }
        }
        recRepo.saveAll(recs);

        // 节点全 done 后归类会变成“最后一个节点”，这里立即重算
        applyWorkType(n, classify(nodes));
        noticeRepo.save(n);

        logService.write(u.userId(), u.username(), "NOTICE_COMPLETE", "#" + id, n.getTitle());
        log.info("通知 #{} 置为整条完成，节点 {} 个、接收单位 {} 个全部完成", id, nodes.size(), recs.size());
        return detailView(id, u, false);
    }

    @Transactional
    public Map<String, Object> uncomplete(Long id, AuthContext.CurrentUser u) {
        Notice n = mustGetActive(id);
        LocalDateTime now = LocalDateTime.now();
        n.setComplete(Boolean.FALSE);
        n.setCompletedAt(null);
        n.setCompletedBy(null);
        n.setUpdatedAt(now);
        noticeRepo.save(n);

        // 撤回：接收单位回 ACCEPTED，节点 done 不动
        List<NoticeRecipient> recs = recRepo.findByNoticeIdOrderByOrgIdAsc(id);
        for (NoticeRecipient r : recs) {
            r.setStatus(NoticeRecipient.ACCEPTED);
            r.setCompletedAt(null);
        }
        recRepo.saveAll(recs);
        logService.write(u.userId(), u.username(), "NOTICE_UNCOMPLETE", "#" + id, n.getTitle());
        log.info("通知 #{} 撤回完成，{} 个接收单位回到 ACCEPTED", id, recs.size());
        return detailView(id, u, false);
    }

    // ==================== 部门受理 / 完成本单位 ====================

    @Transactional
    public Map<String, Object> accept(Long id, AuthContext.CurrentUser u) {
        Notice n = mustGetActive(id);
        NoticeRecipient r = ownRecipient(n.getId(), u);
        if (NoticeRecipient.DONE.equals(r.getStatus())) {
            throw new BizException(BizException.CONFLICT, "本单位已完成，无需再受理");
        }
        LocalDateTime now = LocalDateTime.now();
        r.setStatus(NoticeRecipient.ACCEPTED);
        r.setAcceptedAt(now);
        if (r.getViewedAt() == null) {
            r.setViewedAt(now);
        }
        recRepo.save(r);
        logService.write(u.userId(), u.username(), "ACCEPT", "#" + id, "orgId=" + u.orgId());
        return detailView(id, u, false);
    }

    @Transactional
    public Map<String, Object> unitComplete(Long id, AuthContext.CurrentUser u) {
        Notice n = mustGetActive(id);
        NoticeRecipient r = ownRecipient(n.getId(), u);
        LocalDateTime now = LocalDateTime.now();
        r.setStatus(NoticeRecipient.DONE);
        r.setCompletedAt(now);
        if (r.getViewedAt() == null) {
            r.setViewedAt(now);
        }
        if (r.getAcceptedAt() == null) {
            r.setAcceptedAt(now);
        }
        recRepo.save(r);
        logService.write(u.userId(), u.username(), "UNIT_COMPLETE", "#" + id, "orgId=" + u.orgId());
        return detailView(id, u, false);
    }

    @Transactional
    public Map<String, Object> unitUncomplete(Long id, AuthContext.CurrentUser u) {
        Notice n = mustGetActive(id);
        NoticeRecipient r = ownRecipient(n.getId(), u);
        r.setStatus(NoticeRecipient.ACCEPTED);
        r.setCompletedAt(null);
        recRepo.save(r);
        logService.write(u.userId(), u.username(), "UNIT_UNCOMPLETE", "#" + id, "orgId=" + u.orgId());
        return detailView(id, u, false);
    }

    // ==================== 节点完成（全局） ====================

    @Transactional
    public Map<String, Object> nodeDone(Long noticeId, Long nodeId, boolean done, AuthContext.CurrentUser u) {
        Notice n = mustGetActive(noticeId);
        assertVisible(n, u);
        NoticeNode node = nodeRepo.findById(nodeId)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "节点不存在：" + nodeId));
        if (!Objects.equals(node.getNoticeId(), noticeId)) {
            throw new BizException(BizException.BAD_REQUEST, "节点不属于该通知");
        }
        if (Boolean.TRUE.equals(node.getDone()) == done) {
            // 幂等
            return detailView(noticeId, u, false);
        }
        node.setDone(done);
        node.setDoneAt(done ? LocalDateTime.now() : null);
        node.setDoneBy(done ? u.userId() : null);
        nodeRepo.save(node);

        // 节点状态影响归类，立即重算（R3）
        List<NoticeNode> nodes = nodeRepo.findByNoticeIdOrderByNodeTimeAscIdAsc(noticeId);
        applyWorkType(n, classify(nodes));
        n.setUpdatedAt(LocalDateTime.now());
        noticeRepo.save(n);

        logService.write(u.userId(), u.username(), done ? "NODE_DONE" : "NODE_UNDO",
                "#" + noticeId + "/node#" + nodeId, node.getLabel());
        return detailView(noticeId, u, false);
    }

    /** 清归类变化提示。 */
    @Transactional
    public Map<String, Object> ackTypeChange(Long id, AuthContext.CurrentUser u) {
        Notice n = mustGetActive(id);
        assertVisible(n, u);
        n.setWorkTypeChanged(Boolean.FALSE);
        noticeRepo.save(n);
        return detailView(id, u, false);
    }

    // ==================== 备注 / 置顶 / 提醒（增补 v2 §25.2 ~ §25.5，全部按账号） ====================

    /** 本人置顶的通知 id 集合（列表标 pinned 用）。 */
    private Set<Long> pinnedNoticeIds(Long userId, List<Long> noticeIds) {
        Set<Long> out = new LinkedHashSet<>();
        if (userId == null || noticeIds == null || noticeIds.isEmpty()) {
            return out;
        }
        for (NoticePin p : pinRepo.findByUserIdAndNoticeIdIn(userId, noticeIds)) {
            out.add(p.getNoticeId());
        }
        return out;
    }

    /** 当前账号在这一页通知里的「有改动」通知 id（§32.4，一次批量查，不做 N+1）。 */
    private Set<Long> changedNoticeIds(Long userId, List<Long> noticeIds) {
        Set<Long> out = new LinkedHashSet<>();
        if (userId == null || noticeIds == null || noticeIds.isEmpty()) {
            return out;
        }
        for (NoticeChanged c : changedRepo.findByUserIdAndNoticeIdIn(userId, noticeIds)) {
            out.add(c.getNoticeId());
        }
        return out;
    }

    /**
     * §32.4-1：写备注后该通知<b>所有</b>接收单位回到「未受理」——即四态起始态 UNVIEWED，
     * 同时清空 accepted_at。既有四态语义不变（不新增状态值），单位需重新受理。
     * 不动 completed_at / remind_flag：契约只要求这两列。
     *
     * @return 被重置的行数
     */
    private int resetRecipientsOnRemark(Long noticeId) {
        List<NoticeRecipient> recs = recRepo.findByNoticeIdOrderByOrgIdAsc(noticeId);
        for (NoticeRecipient r : recs) {
            r.setStatus(NoticeRecipient.UNVIEWED);
            r.setAcceptedAt(null);
        }
        if (!recs.isEmpty()) {
            recRepo.saveAll(recs);
        }
        return recs.size();
    }

    /**
     * §32.4-2：给除写备注者本人外的所有相关账号各插一行 notice_changed（去重）。
     * <p>「相关账号」= 能看到这条通知的账号：PRIVATE 通知只有创建者；
     * 其余为中心/管理员/访客（与中心同口径可见）+ 该通知接收单位的部门/技术组账号。
     * 已存在行的不重复插；停用账号不插。
     *
     * @return 本次新插入的行数
     */
    private int markChanged(Notice n, Long writerUserId) {
        Set<Long> targets = relatedUserIds(n);
        targets.remove(writerUserId);
        if (targets.isEmpty()) {
            return 0;
        }
        Set<Long> existed = new LinkedHashSet<>();
        for (NoticeChanged c : changedRepo.findByNoticeIdOrderByUserIdAsc(n.getId())) {
            existed.add(c.getUserId());
        }
        List<NoticeChanged> rows = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();
        for (Long uid : targets) {
            if (existed.contains(uid)) {
                continue;
            }
            NoticeChanged row = new NoticeChanged();
            row.setNoticeId(n.getId());
            row.setUserId(uid);
            row.setCreatedAt(now);
            rows.add(row);
        }
        if (!rows.isEmpty()) {
            changedRepo.saveAll(rows);
        }
        return rows.size();
    }

    /**
     * 「通知内容被改动」的统一触发口（§32.4 写备注 / §36.1 编辑保存共用，只此一份逻辑）：
     * <ol>
     *   <li>该通知所有 {@code notice_recipient} 回 {@code UNVIEWED}，{@code accepted_at} 清空</li>
     *   <li>给除操作者本人外的相关账号各挂一行 {@code notice_changed}（去重）</li>
     * </ol>
     * 动作类操作（受理 / 完成 / 撤回）不走这里——只有「内容变了」才触发。
     *
     * @param n       被改动的通知（需已持久化，有 id）
     * @param actorId 触发人（写备注者 / 编辑者），其本人不挂「有改动」
     */
    private void triggerContentChanged(Notice n, Long actorId) {
        int reset = resetRecipientsOnRemark(n.getId());
        int marked = markChanged(n, actorId);
        log.info("通知 #{} 内容改动：重置 {} 个接收单位状态，标记 {} 个账号有改动（触发人 userId={}）",
                n.getId(), reset, marked, actorId);
    }

    /** 能「看到」该通知的账号 id 集合（与 assertVisible 同口径）。 */
    private Set<Long> relatedUserIds(Notice n) {
        Set<Long> ids = new LinkedHashSet<>();
        if (n.isPrivateScope()) {
            if (n.getCreatorId() != null) {
                ids.add(n.getCreatorId());
            }
            return ids;
        }
        Set<Long> recOrgIds = new HashSet<>();
        for (NoticeRecipient r : recRepo.findByNoticeIdOrderByOrgIdAsc(n.getId())) {
            recOrgIds.add(r.getOrgId());
        }
        for (SysUser su : userRepo.findAll()) {
            if (!Boolean.TRUE.equals(su.getEnabled())) {
                continue;
            }
            String role = su.getRole();
            boolean seesAll = "ADMIN".equals(role) || "HQ".equals(role) || "GUEST".equals(role);
            boolean unitSees = "DEPT".equals(role) && su.getOrgId() != null
                    && recOrgIds.contains(su.getOrgId());
            if (seesAll || unitSees) {
                ids.add(su.getId());
            }
        }
        return ids;
    }

    /**
     * 写自己的备注（§25.2）：{@code content} 为空 = 删除自己那条；否则新增或覆盖，
     * 绝不触碰别人的记录。
     */
    @Transactional
    public Map<String, Object> remark(Long id, Map<String, Object> body, AuthContext.CurrentUser u) {
        Notice n = mustGetActive(id);
        assertVisible(n, u);
        String content = Json.str(body, "content");
        NoticeRemark exist = remarkRepo.findByNoticeIdAndUserId(id, u.userId()).orElse(null);
        if (content == null || content.isBlank()) {
            if (exist != null) {
                remarkRepo.delete(exist);
                log.info("账号 {} 删除通知 #{} 的备注", u.username(), id);
            }
        } else {
            String text = content.trim();
            if (text.length() > 2000) {
                text = text.substring(0, 2000);
            }
            LocalDateTime now = LocalDateTime.now();
            if (exist == null) {
                exist = new NoticeRemark();
                exist.setNoticeId(id);
                exist.setUserId(u.userId());
                exist.setCreatedAt(now);
            }
            exist.setOrgName(orgNameOf(u.orgId()));
            exist.setDisplayName(displayNameOf(u.userId()));
            exist.setContent(text);
            exist.setUpdatedAt(now);
            remarkRepo.save(exist);
            log.info("账号 {} 写入通知 #{} 的备注", u.username(), id);
            // §32.4：写备注即视为「改了通知」—— 接收单位全部回到未受理，
            // 并给除写备注者本人外的相关账号各挂一个「有改动」标记
            triggerContentChanged(n, u.userId());
        }
        return detailView(id, u, false);
    }

    /** 置顶（§25.4）：幂等，重复置顶不报错。 */
    @Transactional
    public Map<String, Object> pin(Long id, AuthContext.CurrentUser u) {
        Notice n = mustGetActive(id);
        assertVisible(n, u);
        if (!pinRepo.existsByNoticeIdAndUserId(id, u.userId())) {
            NoticePin p = new NoticePin();
            p.setNoticeId(id);
            p.setUserId(u.userId());
            p.setCreatedAt(LocalDateTime.now());
            pinRepo.save(p);
        }
        return pinState(id, u, true);
    }

    /** 取消置顶：没置顶过也不报错。 */
    @Transactional
    public Map<String, Object> unpin(Long id, AuthContext.CurrentUser u) {
        Notice n = mustGetActive(id);
        assertVisible(n, u);
        pinRepo.findByNoticeIdAndUserId(id, u.userId()).ifPresent(pinRepo::delete);
        return pinState(id, u, false);
    }

    private Map<String, Object> pinState(Long id, AuthContext.CurrentUser u, boolean pinned) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("noticeId", id);
        data.put("pinned", pinned);
        return data;
    }

    /** 设置/覆盖提醒（§25.5）：remindAt 支持 {@code yyyy-MM-dd HH:mm} 与 {@code HH:mm}（今天）。 */
    @Transactional
    public Map<String, Object> setReminder(Long id, Map<String, Object> body, AuthContext.CurrentUser u) {
        Notice n = mustGetActive(id);
        assertVisible(n, u);
        LocalDateTime remindAt = parseRemindAt(Json.str(body, "remindAt", "remind_at", "time"));
        NoticeReminder r = reminderRepo.findByNoticeIdAndUserId(id, u.userId()).orElse(null);
        LocalDateTime now = LocalDateTime.now();
        if (r == null) {
            r = new NoticeReminder();
            r.setNoticeId(id);
            r.setUserId(u.userId());
            r.setCreatedAt(now);
        }
        r.setRemindAt(remindAt);
        r.setFired(Boolean.FALSE);
        reminderRepo.save(r);
        log.info("账号 {} 设置通知 #{} 的提醒时间 {}", u.username(), id, remindAt);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("noticeId", id);
        data.put("remindAt", DateParser.format(remindAt));
        data.put("fired", false);
        return data;
    }

    /** 取消提醒。 */
    @Transactional
    public Map<String, Object> cancelReminder(Long id, AuthContext.CurrentUser u) {
        Notice n = mustGetActive(id);
        assertVisible(n, u);
        reminderRepo.findByNoticeIdAndUserId(id, u.userId()).ifPresent(reminderRepo::delete);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("noticeId", id);
        data.put("remindAt", null);
        return data;
    }

    /**
     * 到点提醒（§25.5）：当前账号 {@code remind_at <= now 且 fired=0} 的提醒，
     * 返回后立刻置 fired=1 —— 同一条只弹一次。
     */
    @Transactional
    public List<Map<String, Object>> dueReminders(AuthContext.CurrentUser u) {
        List<NoticeReminder> due = reminderRepo
                .findByUserIdAndFiredFalseAndRemindAtLessThanEqual(u.userId(), LocalDateTime.now());
        List<Map<String, Object>> out = new ArrayList<>();
        if (due.isEmpty()) {
            return out;
        }
        List<NoticeReminder> save = new ArrayList<>();
        for (NoticeReminder r : due) {
            Notice n = noticeRepo.findById(r.getNoticeId()).orElse(null);
            // 通知已删/回收站/无权查看 → 不再弹，直接标记已推送，避免反复骚扰
            boolean usable = n != null && !n.isRecycled()
                    && (!n.isPrivateScope() || Objects.equals(n.getCreatorId(), u.userId()));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("noticeId", r.getNoticeId());
            m.put("title", n == null ? null : n.getTitle());
            m.put("remindAt", DateParser.format(r.getRemindAt()));
            m.put("fired", true);
            if (usable) {
                out.add(m);
            }
            r.setFired(Boolean.TRUE);
            save.add(r);
        }
        reminderRepo.saveAll(save);
        log.info("账号 {} 到点提醒 {} 条（有效 {} 条）", u.username(), due.size(), out.size());
        return out;
    }

    /** remindAt 解析：优先 {@code yyyy-MM-dd HH:mm[:ss]}，允许只写 {@code HH:mm}（当天）。 */
    private LocalDateTime parseRemindAt(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BizException(BizException.BAD_REQUEST,
                    "提醒时间不能为空，格式 yyyy-MM-dd HH:mm");
        }
        String s = raw.trim().replace('/', '-').replace('T', ' ').replaceAll("\\s+", " ");
        try {
            int space = s.indexOf(' ');
            if (space < 0) {
                // 只有时刻：今天
                return LocalDateTime.of(LocalDate.now(), parseClock(s));
            }
            LocalDate day = LocalDate.parse(s.substring(0, space));
            String rest = s.substring(space + 1).trim();
            return rest.isEmpty() ? day.atTime(9, 0) : LocalDateTime.of(day, parseClock(rest));
        } catch (RuntimeException e) {
            throw new BizException(BizException.BAD_REQUEST,
                    "提醒时间格式应为 yyyy-MM-dd HH:mm，实际为：" + raw);
        }
    }

    /** HH:mm / H:mm / HH:mm:ss → LocalTime。 */
    private static java.time.LocalTime parseClock(String raw) {
        String t = raw.trim();
        if (t.length() == 4) {
            t = "0" + t;
        }
        if (t.length() == 5) {
            t = t + ":00";
        }
        return java.time.LocalTime.parse(t);
    }

    private String orgNameOf(Long orgId) {
        return orgId == null ? null : orgRepo.findById(orgId).map(Org::getName).orElse(null);
    }

    private String displayNameOf(Long userId) {
        return userRepo.findById(userId).map(su -> su.getDisplayName() == null
                || su.getDisplayName().isBlank() ? su.getUsername() : su.getDisplayName()).orElse(null);
    }

    // ==================== 清理（R7） ====================

    @Transactional
    public Map<String, Object> purge(String beforeDateRaw, AuthContext.CurrentUser u) {
        if (beforeDateRaw == null || beforeDateRaw.isBlank()) {
            throw new BizException(BizException.BAD_REQUEST, "beforeDate 不能为空，格式 yyyy-MM-dd");
        }
        LocalDate beforeDate;
        try {
            beforeDate = LocalDate.parse(beforeDateRaw.trim().substring(0,
                    Math.min(10, beforeDateRaw.trim().length())));
        } catch (RuntimeException e) {
            throw new BizException(BizException.BAD_REQUEST,
                    "beforeDate 格式应为 yyyy-MM-dd，实际为：" + beforeDateRaw);
        }
        LocalDateTime cutoff = beforeDate.atTime(23, 59, 59);

        // 口径（增补 v2 §13.1，覆盖 v1 R7）：只删「已完成且过期」的通知。
        //   候选集 = complete=1 且（最晚节点 node_time < cutoff；无节点用 created_at）
        //   未完成的通知既不在候选集里，也不阻断本次清理 —— 只计入 skipped。
        List<Notice> all = noticeRepo.findAll();
        Map<Long, LocalDateTime> latestNode = new HashMap<>();
        Map<Long, Integer> nodeCount = new HashMap<>();
        for (NoticeNode node : nodeRepo.findAll()) {
            nodeCount.merge(node.getNoticeId(), 1, Integer::sum);
            if (node.getNodeTime() != null) {
                latestNode.merge(node.getNoticeId(), node.getNodeTime(),
                        (a, b) -> a.isAfter(b) ? a : b);
            }
        }
        List<Notice> candidates = new ArrayList<>();
        List<Notice> incomplete = new ArrayList<>();
        for (Notice n : all) {
            if (n.isRecycled()) {
                // 回收站里的通知由回收站清理负责，这里不参与也不阻断
                continue;
            }
            LocalDateTime effective = nodeCount.containsKey(n.getId())
                    ? latestNode.get(n.getId()) : n.getCreatedAt();
            if (effective == null || !effective.isBefore(cutoff)) {
                continue;
            }
            if (Boolean.TRUE.equals(n.getComplete())) {
                candidates.add(n);
            } else {
                incomplete.add(n);
            }
        }
        int skipped = incomplete.size();

        if (candidates.isEmpty()) {
            Map<String, Object> empty = new LinkedHashMap<>();
            empty.put("deleted", 0);
            empty.put("skipped", skipped);
            empty.put("notices", List.of());
            empty.put("backup", null);
            empty.put("message", skipped == 0
                    ? "截止 " + beforeDate + " 没有满足条件的已完成通知，未执行备份与删除"
                    : "截止 " + beforeDate + " 没有已完成且过期的通知（" + skipped
                    + " 条未完成的通知按口径保留，不删也不阻断），未执行备份与删除");
            return empty;
        }

        // 删除前强制做年度快照备份；快照失败 → 整体失败，一条都不删
        BackupRecord backup;
        try {
            backup = backupService.snapshotBeforePurge();
        } catch (Exception e) {
            log.error("清理前备份失败，已拒绝删除", e);
            throw new BizException(BizException.PURGE_REFUSED, "拒绝清理：删除前备份失败：" + e.getMessage());
        }

        // 级联删除候选集（未完成的一条都不动）
        List<Long> deletedIds = new ArrayList<>();
        for (Notice n : candidates) {
            nodeRepo.deleteByNoticeId(n.getId());
            recRepo.deleteByNoticeId(n.getId());
            remarkRepo.deleteByNoticeId(n.getId());
            pinRepo.deleteByNoticeId(n.getId());
            reminderRepo.deleteByNoticeId(n.getId());
            changedRepo.deleteByNoticeId(n.getId());
            noticeRepo.delete(n);
            deletedIds.add(n.getId());
        }
        logService.write(u.userId(), u.username(), "PURGE", "beforeDate=" + beforeDate,
                "删除 " + deletedIds.size() + " 条已完成，跳过 " + skipped + " 条未完成，备份 "
                        + backup.getFilePath());
        log.info("清理完成：截止 {}，删除 {} 条已完成通知，按口径跳过 {} 条未完成，备份 {}",
                beforeDate, deletedIds.size(), skipped, backup.getFilePath());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("deleted", deletedIds.size());
        data.put("skipped", skipped);
        data.put("notices", deletedIds);
        Map<String, Object> bk = new LinkedHashMap<>();
        bk.put("path", backup.getFilePath());
        bk.put("sizeBytes", backup.getSizeBytes());
        bk.put("status", backup.getStatus());
        data.put("backup", bk);
        return data;
    }

    // ==================== 组装 ====================

    private Map<String, Object> toItem(Notice n, List<NoticeNode> nodes, List<NoticeRecipient> recs,
                                       Map<Long, String> orgNames, int seq, boolean withContent,
                                       boolean highlight) {
        ClassifyResult c = classify(nodes);
        boolean complete = Boolean.TRUE.equals(n.getComplete());

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", n.getId());
        m.put("seq", seq);
        m.put("title", n.getTitle());
        m.put("note", n.getNote());
        m.put("category", n.getCategory());
        m.put("workType", n.getWorkType());
        m.put("workTypeSub", n.getWorkTypeSub());
        m.put("workTypeChanged", Boolean.TRUE.equals(n.getWorkTypeChanged()));
        m.put("nodes", nodeViews(nodes));
        m.put("activeNodeTime", DateParser.format(c.activeNodeTime()));
        m.put("nodeCount", nodes.size());
        // 增补 v2 §18.2 + §31.1：后端是标红的唯一裁定者，阈值取 app.notice.long-threshold-days(3)。
        // 口径 = 「节点日期 - 今天」的天数差（已过期为负数，同样标红）；通知整体已完成一律不红。
        Long activeDiff = c.activeNodeTime() == null ? null : dateDiffDays(c.activeNodeTime());
        m.put("redFlag", !complete && activeDiff != null && activeDiff <= longThresholdDays);
        m.put("overdue", !complete && activeDiff != null && activeDiff < 0);
        m.put("highlight", highlight);
        m.put("complete", complete);
        m.put("noticeDate", n.getNoticeDate() == null ? null : n.getNoticeDate().toString());
        m.put("createdAt", DateParser.format(n.getCreatedAt()));
        m.put("completedAt", DateParser.format(n.getCompletedAt()));
        m.put("unitSummary", unitSummary(recs));
        m.put("units", unitViews(recs, orgNames));
        if (withContent) {
            m.put("content", n.getContent());
        }
        return m;
    }

    private List<Map<String, Object>> nodeViews(List<NoticeNode> nodes) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (NoticeNode nd : nodes) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", nd.getId());
            m.put("nodeTime", DateParser.format(nd.getNodeTime()));
            m.put("label", nd.getLabel());
            m.put("done", Boolean.TRUE.equals(nd.getDone()));
            m.put("doneAt", DateParser.format(nd.getDoneAt()));
            m.put("seq", nd.getSeq());
            // 增补 v2 §18.1/18.2 + §21 + §31.1：每节点独立判红，口径 = (节点日期 - 今天) ≤ 阈值，
            // 已过期（差值为负）同样算红；已完成节点一律不标红（§21）。
            Long days = nd.getNodeTime() == null ? null : dateDiffDays(nd.getNodeTime());
            boolean nodeDone = Boolean.TRUE.equals(nd.getDone());
            m.put("nodeRedFlag", !nodeDone && days != null && days <= longThresholdDays);
            out.add(m);
        }
        return out;
    }

    private List<Map<String, Object>> unitViews(List<NoticeRecipient> recs, Map<Long, String> orgNames) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (NoticeRecipient r : recs) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("orgId", r.getOrgId());
            m.put("orgName", orgNames.get(r.getOrgId()));
            m.put("status", r.getStatus());
            m.put("statusText", STATUS_TEXT.getOrDefault(r.getStatus(), r.getStatus()));
            m.put("viewedAt", DateParser.format(r.getViewedAt()));
            m.put("acceptedAt", DateParser.format(r.getAcceptedAt()));
            m.put("completedAt", DateParser.format(r.getCompletedAt()));
            out.add(m);
        }
        return out;
    }

    private String unitSummary(List<NoticeRecipient> recs) {
        int total = recs.size();
        int viewed = 0;
        int done = 0;
        for (NoticeRecipient r : recs) {
            if (!NoticeRecipient.UNVIEWED.equals(r.getStatus())) {
                viewed++;
            }
            if (NoticeRecipient.DONE.equals(r.getStatus())) {
                done++;
            }
        }
        return viewed + "/" + total + " 已查看 · " + done + "/" + total + " 已完成";
    }

    // ==================== R3 / R4 归类 ====================

    private record ClassifyResult(String workType, String subType, LocalDateTime activeNodeTime, Long days) {
    }

    private ClassifyResult classify(List<NoticeNode> nodesAsc) {
        if (nodesAsc == null || nodesAsc.isEmpty()) {
            // 无节点 → NONE，且按契约归为 SHORT
            return new ClassifyResult("SHORT", "NONE", null, null);
        }
        NoticeNode active = null;
        for (NoticeNode nd : nodesAsc) {
            if (!Boolean.TRUE.equals(nd.getDone())) {
                active = nd;
                break;
            }
        }
        if (active == null) {
            active = nodesAsc.get(nodesAsc.size() - 1);
        }
        long days = ceilDays(active.getNodeTime());
        String sub = nodesAsc.size() >= 2 ? "MULTI" : "FAR_SINGLE";
        String workType = days <= longThresholdDays ? "SHORT" : "LONG";
        return new ClassifyResult(workType, sub, active.getNodeTime(), days);
    }

    private static long ceilDays(LocalDateTime nodeTime) {
        long diffMs = Duration.between(LocalDateTime.now(), nodeTime).toMillis();
        return (long) Math.ceil(diffMs / 86400000.0);
    }

    /**
     * 标红口径（增补 v2 §31.1）：「节点日期 - 今天」的自然日差，已过期为负数。
     * <p>与 {@link #ceilDays} 不同：那条按毫秒向上取整，用于归类（SHORT/LONG）与 overdue，
     * 依赖当天时刻；标红只比日期，节点写 23:59 也不会被多算一天。
     */
    private static long dateDiffDays(LocalDateTime nodeTime) {
        return java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(), nodeTime.toLocalDate());
    }

    /** 归类变化则落库；返回是否发生变化。 */
    private boolean applyWorkType(Notice n, ClassifyResult c) {
        boolean changed = false;
        String newType = c.workType();
        if (!Objects.equals(n.getWorkType(), newType)) {
            if (n.getWorkType() != null) {
                // 已有旧值才视为“归类发生变化”，新建不算
                n.setPrevWorkType(n.getWorkType());
                n.setWorkTypeChanged(Boolean.TRUE);
            }
            n.setWorkType(newType);
            changed = true;
        }
        if (!Objects.equals(n.getWorkTypeSub(), c.subType())) {
            n.setWorkTypeSub(c.subType());
            changed = true;
        }
        return changed;
    }

    private void refreshWorkTypes(List<Long> noticeIds) {
        if (noticeIds == null || noticeIds.isEmpty()) {
            return;
        }
        List<Notice> notices = noticeRepo.findByIdIn(noticeIds);
        Map<Long, List<NoticeNode>> nodesByNotice = groupNodes(noticeIds);
        List<Notice> changed = new ArrayList<>();
        for (Notice n : notices) {
            if (applyWorkType(n, classify(nodesByNotice.getOrDefault(n.getId(), List.of())))) {
                changed.add(n);
            }
        }
        if (!changed.isEmpty()) {
            noticeRepo.saveAll(changed);
        }
    }

    // ==================== 跨页全选：当前筛选下全部 id（增补 v2 §19.3） ====================

    /**
     * 与 {@link #list} 使用完全相同的筛选口径（Tab / 关键字 / workTypes / 可见范围 / 排序），
     * 返回当前筛选下全部通知 id（不含回收站），供前端「选择全部 N 条」使用。
     */
    @Transactional
    public List<Long> listIds(ListQuery q, AuthContext.CurrentUser u) {
        String tab = normalizeTab(q.tab());
        String sort = "nodeTime".equalsIgnoreCase(q.sort()) ? "nodeTime" : "createdAt";
        String order = "asc".equalsIgnoreCase(q.order()) ? "asc" : "desc";
        Long unitOrgId = scope.readOrgId(u);
        if (!scope.isHqLevel(u) && unitOrgId == null) {
            throw new BizException(BizException.FORBIDDEN, "当前账号未绑定单位，无法查看通知");
        }
        List<String> workTypes = q.workTypes() == null ? List.of() : q.workTypes().stream()
                .filter(t -> "LONG".equals(t) || "SHORT".equals(t)).distinct().toList();

        // 1) 基础条件（与列表同一份 buildWhere）
        Map<String, Object> baseParams = new HashMap<>();
        String baseWhere = buildWhere(tab, q.keyword(), unitOrgId, null, baseParams, u.userId());

        // 2) 读取时重算归类（R3），保证 workTypes 过滤与列表一致
        refreshWorkTypes(queryIds(baseWhere, baseParams));

        // 3) 带类型筛选的全量 id（排序与列表一致，不翻页）
        Map<String, Object> params = new HashMap<>(baseParams);
        String where = buildWhere(tab, q.keyword(), unitOrgId, workTypes, params, u.userId());
        return queryAllIds(where, params, buildOrder(sort, order, unitOrgId != null),
                unitOrgId, u.userId());
    }

    // ==================== 批量操作（增补 v2 §19.3） ====================

    /** 单次批量上限（增补 v2 §19.3） */
    public static final int BATCH_MAX = 200;

    /** 单条批处理动作：抛异常即该条进 failed，绝不影响其余条目。 */
    private interface BatchItem {
        void apply(Long id);
    }

    /** 批量完成（HQ/ADMIN）：级联与单条 complete 完全一致。 */
    public Map<String, Object> batchComplete(List<Long> ids, AuthContext.CurrentUser u) {
        return runBatch("BATCH_COMPLETE", "批量完成", ids, u, id -> doBatchComplete(id, u));
    }

    /** 批量撤回完成（HQ/ADMIN）。 */
    public Map<String, Object> batchUncomplete(List<Long> ids, AuthContext.CurrentUser u) {
        return runBatch("BATCH_UNCOMPLETE", "批量撤回完成", ids, u, id -> doBatchUncomplete(id, u));
    }

    /** 批量提醒下级（HQ/ADMIN）：orgIds 缺省=全部接收单位。 */
    public Map<String, Object> batchRemind(List<Long> ids, List<Long> orgIds, AuthContext.CurrentUser u) {
        List<Long> targets = orgIds == null ? List.of() : orgIds;
        return runBatch("BATCH_REMIND", "批量提醒", ids, u, id -> doBatchRemind(id, targets));
    }

    /** 批量删除（HQ/ADMIN）：软删除，进回收站（§18.3）。 */
    public Map<String, Object> batchDelete(List<Long> ids, AuthContext.CurrentUser u) {
        return runBatch("BATCH_DELETE", "批量删除（放入回收站）", ids, u, id -> doBatchDelete(id, u));
    }

    /** 批量受理（DEPT，本单位）。 */
    public Map<String, Object> batchAccept(List<Long> ids, AuthContext.CurrentUser u) {
        return runBatch("BATCH_ACCEPT", "批量受理", ids, u, id -> doBatchAccept(id, u));
    }

    /** 批量完成本单位（DEPT，本单位）。 */
    public Map<String, Object> batchUnitComplete(List<Long> ids, AuthContext.CurrentUser u) {
        return runBatch("BATCH_UNIT_COMPLETE", "批量完成本单位", ids, u, id -> doBatchUnitComplete(id, u));
    }

    /** 批量撤回本单位完成（DEPT，本单位）。 */
    public Map<String, Object> batchUnitUncomplete(List<Long> ids, AuthContext.CurrentUser u) {
        return runBatch("BATCH_UNIT_UNCOMPLETE", "批量撤回本单位完成", ids, u, id -> doBatchUnitUncomplete(id, u));
    }

    /**
     * 批量执行骨架：参数校验 → 逐条独立事务 → 只写一条 sys_log。
     * 每条一个 REQUIRES_NEW 事务，某条越权/不存在/已删除/状态不允许只回滚它自己。
     */
    private Map<String, Object> runBatch(String action, String label, List<Long> rawIds,
                                         AuthContext.CurrentUser u, BatchItem item) {
        List<Long> ids = checkBatchIds(rawIds);
        List<Long> succeeded = new ArrayList<>();
        List<Map<String, Object>> failed = new ArrayList<>();
        for (Long id : ids) {
            try {
                batchTx.executeWithoutResult(status -> item.apply(id));
                succeeded.add(id);
            } catch (Exception e) {
                failed.add(batchFailure(id, e));
            }
        }
        // 一次批量只留一条痕迹：只记条数，不逐条写
        logService.write(u.userId(), u.username(), action,
                "succeeded=" + succeeded.size() + ", failed=" + failed.size(),
                label + " 共 " + ids.size() + " 条：成功 " + succeeded.size() + " 条，失败 "
                        + failed.size() + " 条");
        log.info("{}：请求 {} 条，成功 {} 条，失败 {} 条 {}", label, ids.size(), succeeded.size(),
                failed.size(), failed);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("succeeded", succeeded);
        data.put("failed", failed);
        return data;
    }

    /** 批量参数校验：空数组 / 上限 200 / 去重（增补 v2 §19.3 约束）。 */
    private List<Long> checkBatchIds(List<Long> rawIds) {
        if (rawIds == null || rawIds.isEmpty()) {
            throw new BizException(BizException.BAD_REQUEST, "请先选择通知");
        }
        if (rawIds.size() > BATCH_MAX) {
            throw new BizException(BizException.BAD_REQUEST,
                    "单次批量上限 " + BATCH_MAX + " 条，请分批操作（本次 " + rawIds.size() + " 条）");
        }
        Set<Long> seen = new LinkedHashSet<>();
        List<Long> ids = new ArrayList<>();
        for (Long id : rawIds) {
            if (id != null && seen.add(id)) {
                ids.add(id);
            }
        }
        if (ids.isEmpty()) {
            throw new BizException(BizException.BAD_REQUEST, "请先选择通知");
        }
        return ids;
    }

    /** 单条失败原因：可读中文，不外泄堆栈。 */
    private Map<String, Object> batchFailure(Long id, Exception e) {
        String reason;
        if (e instanceof BizException be) {
            reason = be.getMessage();
        } else {
            log.warn("批量操作 #{} 失败", id, e);
            reason = "操作失败：" + e.getClass().getSimpleName();
        }
        if (reason == null || reason.isBlank()) {
            reason = "操作失败";
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("reason", reason);
        return m;
    }

    /** 批量的取数口径：不存在与已软删统一按「通知不存在或已删除」处理（§18.3）。 */
    private Notice mustGetActiveForBatch(Long id) {
        Notice n = noticeRepo.findById(id).orElse(null);
        if (n == null || n.isRecycled()) {
            throw new BizException(BizException.NOT_FOUND, "通知不存在或已删除：" + id);
        }
        return n;
    }

    private void doBatchComplete(Long id, AuthContext.CurrentUser u) {
        Notice n = mustGetActiveForBatch(id);
        LocalDateTime now = LocalDateTime.now();
        n.setComplete(Boolean.TRUE);
        n.setCompletedAt(now);
        n.setCompletedBy(u.userId());
        n.setUpdatedAt(now);
        noticeRepo.save(n);

        List<NoticeNode> nodes = nodeRepo.findByNoticeIdOrderByNodeTimeAscIdAsc(id);
        for (NoticeNode node : nodes) {
            if (!Boolean.TRUE.equals(node.getDone())) {
                node.setDone(Boolean.TRUE);
                node.setDoneAt(now);
                node.setDoneBy(u.userId());
            }
        }
        nodeRepo.saveAll(nodes);

        List<NoticeRecipient> recs = recRepo.findByNoticeIdOrderByOrgIdAsc(id);
        for (NoticeRecipient r : recs) {
            r.setStatus(NoticeRecipient.DONE);
            r.setCompletedAt(now);
            if (r.getViewedAt() == null) {
                r.setViewedAt(now);
            }
        }
        recRepo.saveAll(recs);

        applyWorkType(n, classify(nodes));
        noticeRepo.save(n);
    }

    private void doBatchUncomplete(Long id, AuthContext.CurrentUser u) {
        Notice n = mustGetActiveForBatch(id);
        n.setComplete(Boolean.FALSE);
        n.setCompletedAt(null);
        n.setCompletedBy(null);
        n.setUpdatedAt(LocalDateTime.now());
        noticeRepo.save(n);

        List<NoticeRecipient> recs = recRepo.findByNoticeIdOrderByOrgIdAsc(id);
        for (NoticeRecipient r : recs) {
            r.setStatus(NoticeRecipient.ACCEPTED);
            r.setCompletedAt(null);
        }
        recRepo.saveAll(recs);
    }

    private void doBatchRemind(Long id, List<Long> orgIds) {
        mustGetActiveForBatch(id);
        List<NoticeRecipient> recs = recRepo.findByNoticeIdOrderByOrgIdAsc(id);
        if (recs.isEmpty()) {
            throw new BizException(BizException.CONFLICT, "该通知没有接收单位，无法提醒");
        }
        Set<Long> all = new LinkedHashSet<>();
        recs.forEach(r -> all.add(r.getOrgId()));
        Set<Long> targets = (orgIds == null || orgIds.isEmpty()) ? all : new LinkedHashSet<>(orgIds);
        targets.retainAll(all);
        if (targets.isEmpty()) {
            throw new BizException(BizException.BAD_REQUEST, "指定单位均不是该通知的接收单位");
        }
        LocalDateTime now = LocalDateTime.now();
        List<NoticeRecipient> save = new ArrayList<>();
        for (NoticeRecipient r : recs) {
            if (!targets.contains(r.getOrgId()) || NoticeRecipient.DONE.equals(r.getStatus())) {
                continue;
            }
            r.setRemindFlag(Boolean.TRUE);
            r.setRemindedAt(now);
            save.add(r);
        }
        if (save.isEmpty()) {
            throw new BizException(BizException.CONFLICT, "所选单位均已完成，无需提醒");
        }
        recRepo.saveAll(save);
    }

    private void doBatchDelete(Long id, AuthContext.CurrentUser u) {
        Notice n = mustGetActiveForBatch(id);
        LocalDateTime now = LocalDateTime.now();
        n.setDeleted(Boolean.TRUE);
        n.setDeletedAt(now);
        n.setDeletedBy(u.userId());
        n.setUpdatedAt(now);
        noticeRepo.save(n);
    }

    private void doBatchAccept(Long id, AuthContext.CurrentUser u) {
        mustGetActiveForBatch(id);
        NoticeRecipient r = ownRecipient(id, u);
        if (NoticeRecipient.DONE.equals(r.getStatus())) {
            throw new BizException(BizException.CONFLICT, "本单位已完成，无需再受理");
        }
        LocalDateTime now = LocalDateTime.now();
        r.setStatus(NoticeRecipient.ACCEPTED);
        r.setAcceptedAt(now);
        if (r.getViewedAt() == null) {
            r.setViewedAt(now);
        }
        recRepo.save(r);
    }

    private void doBatchUnitComplete(Long id, AuthContext.CurrentUser u) {
        mustGetActiveForBatch(id);
        NoticeRecipient r = ownRecipient(id, u);
        LocalDateTime now = LocalDateTime.now();
        r.setStatus(NoticeRecipient.DONE);
        r.setCompletedAt(now);
        if (r.getViewedAt() == null) {
            r.setViewedAt(now);
        }
        if (r.getAcceptedAt() == null) {
            r.setAcceptedAt(now);
        }
        recRepo.save(r);
    }

    private void doBatchUnitUncomplete(Long id, AuthContext.CurrentUser u) {
        mustGetActiveForBatch(id);
        NoticeRecipient r = ownRecipient(id, u);
        r.setStatus(NoticeRecipient.ACCEPTED);
        r.setCompletedAt(null);
        recRepo.save(r);
    }

    // ==================== SQL 查询 ====================

    private String normalizeTab(String tab) {
        if (tab == null) {
            return "all";
        }
        return switch (tab.trim().toLowerCase()) {
            case "today" -> "today";
            case "earlier" -> "earlier";
            case "done" -> "done";
            default -> "all";
        };
    }

    /** R5 Tab 口径 + R6 类型筛选 + 关键字 + 数据可见性 + 可见范围（§25.7）。 */
    private String buildWhere(String tab, String keyword, Long unitOrgId, List<String> workTypes,
                              Map<String, Object> params, Long viewerId) {
        StringBuilder sb = new StringBuilder(" where 1=1 ");
        // 增补 v2 §18.3：所有列表/统计口径都排除回收站里的通知（存量行 deleted 可能为 NULL）
        sb.append(" and coalesce(n.deleted, 0) = 0 ");
        // 增补 v2 §25.7：PRIVATE 只有创建者可见；存量 scope 为 NULL 一律按 SHARED
        sb.append(" and (n.scope is null or n.scope <> 'PRIVATE' or n.creator_id = :viewerId) ");
        params.put("viewerId", viewerId == null ? -1L : viewerId);
        if (unitOrgId != null) {
            sb.append(" and exists (select 1 from notice_recipient r where r.notice_id = n.id and r.org_id = :orgId) ");
            params.put("orgId", unitOrgId);
        }
        switch (tab) {
            // 增补 v2 §24.1：today/earlier 改用 notice_date（覆盖 §3 R5 的 created_at 口径）
            case "today" -> sb.append(" and n.complete = 0 and n.notice_date = curdate() ");
            case "earlier" -> sb.append(" and n.complete = 0 and n.notice_date < curdate() ");
            case "done" -> sb.append(" and n.complete = 1 ");
            default -> sb.append(" and n.complete = 0 ");
        }
        if (keyword != null && !keyword.isBlank()) {
            sb.append(" and (n.title like :kw or n.note like :kw or n.content like :kw) ");
            params.put("kw", "%" + keyword.trim() + "%");
        }
        if (workTypes != null && !workTypes.isEmpty()) {
            sb.append(" and n.work_type in (:wtypes) ");
            params.put("wtypes", workTypes);
        }
        return sb.toString();
    }

    /** 排序在 SQL 层完成：本人置顶最前 → nodeTime 用「当前有效节点时间」，无节点排最后。 */
    private String buildOrder(String sort, String order, boolean unit) {
        boolean asc = "asc".equalsIgnoreCase(order);
        String expr = "coalesce(t.first_undone, t.last_node)";
        StringBuilder sb = new StringBuilder(" order by ");
        // 增补 v2 §25.4：当前账号置顶的排最前，其次才按原排序
        sb.append("t.pinflag desc, ");
        if (unit) {
            // 被提醒的行置顶（黄条只出现一次）
            sb.append("t.hl desc, ");
        }
        if ("nodeTime".equals(sort)) {
            sb.append("(").append(expr).append(" is null) asc, ")
                    .append(expr).append(asc ? " asc" : " desc")
                    .append(", t.id desc");
        } else {
            sb.append("t.ca ").append(asc ? "asc" : "desc")
                    .append(", t.id ").append(asc ? "asc" : "desc");
        }
        return sb.toString();
    }

    private String innerSelect(Long unitOrgId, Long viewerId) {
        return "select n.id as id, n.created_at as ca, "
                + "(select min(x.node_time) from notice_node x where x.notice_id = n.id and x.done = 0) as first_undone, "
                + "(select max(x.node_time) from notice_node x where x.notice_id = n.id) as last_node, "
                // 增补 v2 §25.4：当前账号置顶的排最前（按账号独立）
                + "(select count(*) from notice_pin p where p.notice_id = n.id and p.user_id = "
                + (viewerId == null ? -1L : viewerId) + ") as pinflag "
                + (unitOrgId != null
                ? ", (select r.remind_flag from notice_recipient r where r.notice_id = n.id and r.org_id = "
                + unitOrgId + ") as hl "
                : "")
                + " from notice n ";
    }

    private List<Long> queryIds(String where, Map<String, Object> params) {
        String sql = "select n.id from notice n " + where;
        Query query = em.createNativeQuery(sql);
        params.forEach(query::setParameter);
        @SuppressWarnings("unchecked")
        List<Object> rows = query.getResultList();
        List<Long> ids = new ArrayList<>(rows.size());
        for (Object row : rows) {
            ids.add(((Number) row).longValue());
        }
        return ids;
    }

    private long count(String where, Map<String, Object> params) {
        String sql = "select count(*) from notice n " + where;
        Query query = em.createNativeQuery(sql);
        params.forEach(query::setParameter);
        return ((Number) query.getSingleResult()).longValue();
    }

    private List<Long> queryPageIds(String where, Map<String, Object> params, String orderBy,
                                    int limit, int offset, Long unitOrgId, Long viewerId) {
        String sql = "select t.id from (" + innerSelect(unitOrgId, viewerId) + where + ") t " + orderBy
                + " limit " + limit + " offset " + offset;
        Query query = em.createNativeQuery(sql);
        params.forEach(query::setParameter);
        @SuppressWarnings("unchecked")
        List<Object> rows = query.getResultList();
        List<Long> ids = new ArrayList<>(rows.size());
        for (Object row : rows) {
            ids.add(((Number) row).longValue());
        }
        return ids;
    }

    /** 跨页全选（增补 v2 §19.3）：同一套 where/order，不翻页。 */
    private List<Long> queryAllIds(String where, Map<String, Object> params, String orderBy,
                                   Long unitOrgId, Long viewerId) {
        String sql = "select t.id from (" + innerSelect(unitOrgId, viewerId) + where + ") t " + orderBy;
        Query query = em.createNativeQuery(sql);
        params.forEach(query::setParameter);
        @SuppressWarnings("unchecked")
        List<Object> rows = query.getResultList();
        List<Long> ids = new ArrayList<>(rows.size());
        for (Object row : rows) {
            ids.add(((Number) row).longValue());
        }
        return ids;
    }

    /** R1：部门加载列表时，本单位未查看的记录自动置已查看。 */
    private void markViewed(Long orgId, String baseWhere, Map<String, Object> baseParams) {
        // MySQL 不允许在 UPDATE 的 FROM 子查询里直接引用被更新的表（错误 1093），
        // 把 id 集合包成派生表让它先物化，规避自引用限制。
        String sql = "update notice_recipient set status = 'VIEWED', viewed_at = now() "
                + " where org_id = :orgId and status = 'UNVIEWED' "
                + " and notice_id in (select id from (select n.id as id from notice n "
                + baseWhere + ") tmp)";
        Query query = em.createNativeQuery(sql);
        baseParams.forEach(query::setParameter);
        query.setParameter("orgId", orgId);
        int updated = query.executeUpdate();
        if (updated > 0) {
            log.debug("单位 {} 有 {} 条通知自动置为已查看", orgId, updated);
        }
    }

    // ==================== 实体辅助 ====================

    private Notice mustGet(Long id) {
        return noticeRepo.findById(id)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "通知不存在：" + id));
    }

    /** 正常业务只允许操作未删除的通知；回收站里的通知一律按 404 处理（增补 v2 §18.3）。 */
    private Notice mustGetActive(Long id) {
        Notice n = mustGet(id);
        if (n.isRecycled()) {
            throw new BizException(BizException.NOT_FOUND, "通知不存在：" + id);
        }
        return n;
    }

    /** 操作人 id → 姓名（回收站显示「删除人」用），姓名为空时退回账号。 */
    private Map<Long, String> userNameMap() {
        Map<Long, String> map = new HashMap<>();
        for (SysUser su : userRepo.findAll()) {
            String name = (su.getDisplayName() == null || su.getDisplayName().isBlank())
                    ? su.getUsername() : su.getDisplayName();
            map.put(su.getId(), name);
        }
        return map;
    }

    private void assertVisible(Notice n, AuthContext.CurrentUser u) {
        // 增补 v2 §25.7：PRIVATE 通知只有创建者可见，其余账号一律按 404 处理（不泄露存在性）
        if (n.isPrivateScope() && !Objects.equals(n.getCreatorId(), u.userId())) {
            throw new BizException(BizException.NOT_FOUND, "通知不存在：" + n.getId());
        }
        // 增补 v2 §33.1：部门级访客与部门同口径，只有接收单位含本单位才可看
        Long readOrgId = scope.readOrgId(u);
        if (readOrgId == null) {
            return;
        }
        if (recRepo.findByNoticeIdAndOrgId(n.getId(), readOrgId) == null) {
            throw new BizException(BizException.FORBIDDEN, "无权查看该通知");
        }
    }

    private NoticeRecipient ownRecipient(Long noticeId, AuthContext.CurrentUser u) {
        if (u.orgId() == null) {
            throw new BizException(BizException.FORBIDDEN, "当前账号未绑定单位");
        }
        NoticeRecipient r = recRepo.findByNoticeIdAndOrgId(noticeId, u.orgId());
        if (r == null) {
            throw new BizException(BizException.FORBIDDEN, "本单位不是该通知的接收单位");
        }
        return r;
    }

    private Map<Long, String> orgNameMap() {
        Map<Long, String> map = new HashMap<>();
        for (Org o : orgRepo.findAll()) {
            map.put(o.getId(), o.getName());
        }
        return map;
    }

    private Map<Long, List<NoticeNode>> groupNodes(List<Long> noticeIds) {
        Map<Long, List<NoticeNode>> map = new HashMap<>();
        if (noticeIds == null || noticeIds.isEmpty()) {
            return map;
        }
        for (NoticeNode nd : nodeRepo.findByNoticeIdInOrderByNodeTimeAscIdAsc(noticeIds)) {
            map.computeIfAbsent(nd.getNoticeId(), k -> new ArrayList<>()).add(nd);
        }
        return map;
    }

    /** 备注按通知分组（§27.4）：整页一次查询，顺序为 updated_at 升序。 */
    private Map<Long, List<NoticeRemark>> groupRemarks(List<Long> noticeIds) {
        Map<Long, List<NoticeRemark>> map = new HashMap<>();
        if (noticeIds == null || noticeIds.isEmpty()) {
            return map;
        }
        for (NoticeRemark r : remarkRepo.findByNoticeIdInOrderByUpdatedAtAscIdAsc(noticeIds)) {
            map.computeIfAbsent(r.getNoticeId(), k -> new ArrayList<>()).add(r);
        }
        return map;
    }

    private Map<Long, List<NoticeRecipient>> groupRecipients(List<Long> noticeIds) {
        Map<Long, List<NoticeRecipient>> map = new HashMap<>();
        if (noticeIds == null || noticeIds.isEmpty()) {
            return map;
        }
        for (NoticeRecipient r : recRepo.findByNoticeIdInOrderByOrgIdAsc(noticeIds)) {
            map.computeIfAbsent(r.getNoticeId(), k -> new ArrayList<>()).add(r);
        }
        return map;
    }

    // ==================== 请求体解析 ====================

    private record NodeInput(LocalDateTime nodeTime, String label) {
    }

    private void applyFields(Notice n, Map<String, Object> body) {
        String title = Json.str(body, "title");
        String content = Json.str(body, "content");
        if (content == null) {
            content = "";
        }
        if (title == null || title.isBlank()) {
            // 没写标题时取正文首句前 20 字
            title = firstSentence(content);
        }
        if (title.length() > 200) {
            title = title.substring(0, 200);
        }
        String category = Json.strOr(body, "其他", "category");
        if (!CATEGORIES.contains(category)) {
            category = "其他";
        }
        n.setTitle(title);
        n.setContent(content);
        n.setCategory(category);
        n.setNote(Json.str(body, "note"));
        applyNoticeDate(n, body);
    }

    /**
     * 通知日期（§24.1）：body 带 noticeDate 就用它（允许补录过去日期），
     * 不带且当前为空则落今天。created_at 不受影响，仍是真实提交时间。
     */
    private void applyNoticeDate(Notice n, Map<String, Object> body) {
        String raw = Json.str(body, "noticeDate", "notice_date", "noticeDay");
        if (raw == null || raw.isBlank()) {
            if (n.getNoticeDate() == null) {
                n.setNoticeDate(LocalDate.now());
            }
            return;
        }
        String s = raw.trim().replace('/', '-').replace('.', '-');
        if (s.length() > 10) {
            s = s.substring(0, 10);
        }
        try {
            n.setNoticeDate(LocalDate.parse(s));
        } catch (RuntimeException e) {
            throw new BizException(BizException.BAD_REQUEST,
                    "通知日期格式应为 yyyy-MM-dd，实际为：" + raw);
        }
    }

    private static String firstSentence(String content) {
        String t = content.replaceAll("\\s+", " ").trim();
        if (t.isEmpty()) {
            return "未命名通知";
        }
        int cut = t.length();
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if ("。！？!?\n".indexOf(ch) >= 0) {
                cut = i;
                break;
            }
        }
        String s = t.substring(0, Math.min(cut, 20)).trim();
        return s.isEmpty() ? "未命名通知" : s;
    }

    private List<NodeInput> readNodes(Map<String, Object> body) {
        List<NodeInput> out = new ArrayList<>();
        for (Map<String, Object> m : Json.maps(body, "nodes")) {
            String raw = Json.str(m, "nodeTime", "node_time", "time", "date", "value");
            if (raw == null || raw.isBlank()) {
                continue;
            }
            LocalDateTime time = parseTimeOrThrow(raw, "时间节点「" + raw + "」");
            String label = Json.str(m, "label", "name", "text");
            out.add(new NodeInput(time, label));
        }
        out.sort(Comparator.comparing(NodeInput::nodeTime));
        return out;
    }

    private LocalDateTime parseTimeOrThrow(String raw, String hint) {
        try {
            return DateParser.parse(raw).time();
        } catch (DateParser.DateParseException e) {
            throw new BizException(BizException.BAD_REQUEST, hint + "解析失败：" + e.getMessage());
        }
    }

    private List<Long> readOrgIds(Map<String, Object> body) {
        List<Long> orgIds = new ArrayList<>(new LinkedHashSet<>(
                Json.longs(body, "recipientOrgIds", "recipient_org_ids", "orgIds")));
        if (orgIds.isEmpty()) {
            throw new BizException(BizException.BAD_REQUEST, "请选择接收单位（recipientOrgIds 不能为空）");
        }
        Set<Long> known = new java.util.HashSet<>();
        orgRepo.findAll().forEach(o -> known.add(o.getId()));
        List<Long> invalid = orgIds.stream().filter(id -> !known.contains(id)).toList();
        if (!invalid.isEmpty()) {
            throw new BizException(BizException.BAD_REQUEST, "接收单位不存在：" + invalid);
        }
        return orgIds;
    }

    private void saveNodes(Long noticeId, List<NodeInput> inputs) {
        List<NoticeNode> existing = nodeRepo.findByNoticeIdOrderByNodeTimeAscIdAsc(noticeId);
        Map<LocalDateTime, NoticeNode> byTime = new LinkedHashMap<>();
        for (NoticeNode e : existing) {
            byTime.putIfAbsent(e.getNodeTime(), e);
        }
        List<NoticeNode> keep = new ArrayList<>();
        int seq = 1;
        for (NodeInput in : inputs) {
            NoticeNode node = byTime.remove(in.nodeTime());
            if (node == null) {
                node = new NoticeNode();
                node.setNoticeId(noticeId);
                node.setNodeTime(in.nodeTime());
                node.setDone(Boolean.FALSE);
            }
            node.setLabel(in.label());
            node.setSeq(seq++);
            keep.add(node);
        }
        // 移除本次不再包含的节点
        for (NoticeNode gone : byTime.values()) {
            nodeRepo.delete(gone);
        }
        nodeRepo.saveAll(keep);
    }

    private void saveRecipients(Long noticeId, List<Long> orgIds) {
        Set<Long> want = new LinkedHashSet<>(orgIds);
        List<NoticeRecipient> existing = recRepo.findByNoticeIdOrderByOrgIdAsc(noticeId);
        Map<Long, NoticeRecipient> byOrg = new LinkedHashMap<>();
        for (NoticeRecipient r : existing) {
            byOrg.put(r.getOrgId(), r);
        }
        List<NoticeRecipient> add = new ArrayList<>();
        for (Long orgId : want) {
            NoticeRecipient r = byOrg.remove(orgId);
            if (r == null) {
                r = new NoticeRecipient();
                r.setNoticeId(noticeId);
                r.setOrgId(orgId);
                r.setStatus(NoticeRecipient.UNVIEWED);
                r.setRemindFlag(Boolean.FALSE);
                add.add(r);
            }
        }
        for (NoticeRecipient gone : byOrg.values()) {
            recRepo.delete(gone);
        }
        recRepo.saveAll(add);
    }
}
