package com.example.duty.service;

import com.example.duty.common.AuthContext;
import com.example.duty.common.BizException;
import com.example.duty.common.ScopeService;
import com.example.duty.common.Json;
import com.example.duty.entity.Org;
import com.example.duty.entity.RoutineTask;
import com.example.duty.entity.RoutineTaskLog;
import com.example.duty.entity.SysUser;
import com.example.duty.repo.OrgRepository;
import com.example.duty.repo.RoutineTaskLogRepository;
import com.example.duty.repo.RoutineTaskRepository;
import com.example.duty.repo.SysUserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 经常性工作（增补 v2 §32.3、§48）。
 *
 * <p>「约定时间」有两种表达：{@code due_rule + due_time}（§48.2，非 DAILY 周期的推荐形态，
 * 由规则相对今天解析出下一次日期）与旧的 {@code due_date + due_time}（存量数据，
 * {@code due_rule} 为空时生效，不迁移）。{@code period} 只在 {@code cycle=DAILY} 时有意义。
 *
 * <p>提示判定全部在后端：{@code notifyAt = 约定时间 − 提前量}，
 * {@code now >= notifyAt && !done} → 提示中（前端置顶 + 标黄）。提前量按周期固定：
 * DAILY=0、WEEKLY=1 天、MONTHLY=3 天、QUARTERLY/HALFYEARLY/YEARLY=7 天。
 *
 * <p>权限：中心/管理员建改删；部门/技术组只看到发给本单位的并能点「已完成」；访客只读。
 */
@Service
public class RoutineTaskService {

    private static final Logger log = LoggerFactory.getLogger(RoutineTaskService.class);

    /** 提前提示量（天） */
    private static final Map<String, Integer> LEAD_DAYS = Map.of(
            RoutineTask.CYCLE_DAILY, 0,
            RoutineTask.CYCLE_WEEKLY, 1,
            RoutineTask.CYCLE_MONTHLY, 3,
            RoutineTask.CYCLE_QUARTERLY, 7,
            RoutineTask.CYCLE_HALFYEARLY, 7,
            RoutineTask.CYCLE_YEARLY, 7);

    private static final Map<String, String> CYCLE_TEXT = Map.of(
            RoutineTask.CYCLE_DAILY, "每日",
            RoutineTask.CYCLE_WEEKLY, "每周",
            RoutineTask.CYCLE_MONTHLY, "每月",
            RoutineTask.CYCLE_QUARTERLY, "每季度",
            RoutineTask.CYCLE_HALFYEARLY, "每半年",
            RoutineTask.CYCLE_YEARLY, "每年");

    private static final Map<String, String> PERIOD_TEXT = Map.of(
            RoutineTask.PERIOD_AM, "上午",
            RoutineTask.PERIOD_PM, "下午",
            RoutineTask.PERIOD_EVENING, "晚上");

    /** DAILY 只给了 period 没给 due_time 时，用 period 的默认时刻 */
    private static final Map<String, LocalTime> PERIOD_DEFAULT_TIME = Map.of(
            RoutineTask.PERIOD_AM, LocalTime.of(8, 0),
            RoutineTask.PERIOD_PM, LocalTime.of(14, 0),
            RoutineTask.PERIOD_EVENING, LocalTime.of(20, 0));

    /**
     * 各周期允许的规则（增补 v2 §48.2）。DAILY 不用规则（保留 period + 时间）。
     * 非 DAILY 周期必须落到这里的某一项，否则 code=400。
     */
    private static final Map<String, List<String>> CYCLE_RULES = Map.of(
            RoutineTask.CYCLE_WEEKLY, List.of("W1", "W2", "W3", "W4", "W5", "W6", "W7"),
            RoutineTask.CYCLE_MONTHLY, List.of("M_START", "M_MID", "M_END"),
            RoutineTask.CYCLE_QUARTERLY, List.of("Q_START", "Q_END"),
            RoutineTask.CYCLE_HALFYEARLY, List.of("H_START", "H_END"),
            RoutineTask.CYCLE_YEARLY, List.of("Y_START", "Y_END"));

    /** 规则文案（增补 v2 §48.5）：「每周三」「每月月底」「每季度初」「每期初」「每年年初」 */
    private static final Map<String, String> RULE_TEXT = Map.ofEntries(
            Map.entry("W1", "每周一"),
            Map.entry("W2", "每周二"),
            Map.entry("W3", "每周三"),
            Map.entry("W4", "每周四"),
            Map.entry("W5", "每周五"),
            Map.entry("W6", "每周六"),
            Map.entry("W7", "每周日"),
            Map.entry("M_START", "每月月初"),
            Map.entry("M_MID", "每月月中"),
            Map.entry("M_END", "每月月底"),
            Map.entry("Q_START", "每季度初"),
            Map.entry("Q_END", "每季度末"),
            Map.entry("H_START", "每期初"),
            Map.entry("H_END", "每期末"),
            Map.entry("Y_START", "每年年初"),
            Map.entry("Y_END", "每年年末"));

    /** 既没有 due_time 也没有 period 时的兜底时刻 */
    private static final LocalTime FALLBACK_TIME = LocalTime.of(9, 0);

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DATETIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter OUT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final RoutineTaskRepository repo;
    private final RoutineTaskLogRepository logRepo;
    private final OrgRepository orgRepo;
    private final SysUserRepository userRepo;
    private final LogService logService;
    /** 增补 v2 §33.1：部门级访客可见范围与 DEPT 同口径 */
    private final ScopeService scope;

    /** 增补 v2 §34.4：列表分页 size 上限 200 */
    private static final int SIZE_MAX = 200;
    private static final int SIZE_DEFAULT = 50;

    /** 增补 v2 §49.3：完成记录一次最多取 50 条（默认 5） */
    private static final int LOG_LIMIT_MAX = 50;
    private static final int LOG_LIMIT_DEFAULT = 5;

    public RoutineTaskService(RoutineTaskRepository repo, RoutineTaskLogRepository logRepo,
                              OrgRepository orgRepo, SysUserRepository userRepo,
                              LogService logService, ScopeService scope) {
        this.repo = repo;
        this.logRepo = logRepo;
        this.orgRepo = orgRepo;
        this.userRepo = userRepo;
        this.logService = logService;
        this.scope = scope;
    }

    // ==================== 列表 ====================

    /**
     * @param tab all=全部 / due=提示中（未完成且已到提前量） / done=本周期已完成
     */
    @Transactional(readOnly = true)
    public Map<String, Object> list(String tab, AuthContext.CurrentUser u) {
        return list(tab, 1, SIZE_DEFAULT, null, u);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> list(String tab, int page, int size, AuthContext.CurrentUser u) {
        return list(tab, page, size, null, u);
    }

    /**
     * 分页版列表（增补 v2 §34.4）：不传分页参数时是「第一页 50 条 + total」，
     * 老的 {@code total/items/dueCount/doneCount/allCount} 字段全部保留（向后兼容）。
     *
     * <p>增补 v2 §49.4：新增 {@code enabled} 筛选，{@code 1}=只列启用的（默认）、
     * {@code 0}=只列已停用的、{@code all}=全部。
     *
     * @param page 1 起；越界返回空页，不报错
     * @param size 1..200（超过按 200 截断）
     */
    @Transactional(readOnly = true)
    public Map<String, Object> list(String tab, int page, int size, String enabled,
                                    AuthContext.CurrentUser u) {
        String mode = normalizeTab(tab);
        String enabledMode = normalizeEnabled(enabled);
        List<RoutineTask> rows = visibleRows(u);
        LocalDateTime now = LocalDateTime.now();
        Map<Long, String> orgNames = orgNameMap();
        Map<Long, String> userNames = userNameMap();

        // 排序在内存完成：notifyAt 依赖周期提前量与规则解析，无法在 SQL 层表达；
        // 行数受 org 过滤约束（中心最多几十条），不构成全表扫描负担
        LocalDate today = now.toLocalDate();
        Map<Long, LocalDateTime> notifyMap = new HashMap<>();
        for (RoutineTask t : rows) {
            notifyMap.put(t.getId(), resolve(t, today).notifyAt);
        }
        List<RoutineTask> sorted = new ArrayList<>(rows);
        sorted.sort(Comparator
                .comparing((RoutineTask t) -> Boolean.TRUE.equals(t.getDone()))
                .thenComparing(t -> {
                    LocalDateTime n = notifyMap.get(t.getId());
                    return n == null ? LocalDateTime.MAX : n;
                }));

        List<Map<String, Object>> items = new ArrayList<>();
        int dueCount = 0;
        int doneCount = 0;
        int allCount = 0;
        for (RoutineTask t : sorted) {
            boolean isEnabled = !Boolean.FALSE.equals(t.getEnabled());
            Map<String, Object> v = view(t, now, u, orgNames, userNames);
            boolean due = Boolean.TRUE.equals(v.get("notify"));
            boolean doneCycle = Boolean.TRUE.equals(v.get("doneThisCycle"))
                    || Boolean.TRUE.equals(t.getDone());
            if (due) {
                dueCount++;
            }
            if (doneCycle) {
                doneCount++;
            }
            // 计数按「可见范围内」统计，不受 enabled 筛选影响（与 dueCount 口径一致）
            if ("1".equals(enabledMode) && !isEnabled) {
                continue;
            }
            if ("0".equals(enabledMode) && isEnabled) {
                continue;
            }
            allCount++;
            if ("due".equals(mode) && !due) {
                continue;
            }
            if ("done".equals(mode) && !doneCycle) {
                continue;
            }
            items.add(v);
        }

        int p = Math.max(1, page);
        int s = Math.min(SIZE_MAX, Math.max(1, size));
        int total = items.size();
        int from = Math.min(total, (p - 1) * s);
        int to = Math.min(total, from + s);
        List<Map<String, Object>> pageItems = new ArrayList<>(items.subList(from, to));

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("tab", mode);
        data.put("enabled", enabledMode);
        data.put("total", total);
        data.put("items", pageItems);
        data.put("page", p);
        data.put("size", s);
        data.put("dueCount", dueCount);
        data.put("doneCount", doneCount);
        data.put("allCount", allCount);
        return data;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> detail(Long id, AuthContext.CurrentUser u) {
        RoutineTask t = mustGet(id);
        assertVisible(t, u);
        return view(t, LocalDateTime.now(), u, orgNameMap(), userNameMap());
    }

    /** 可见行：中心/管理员/中心级访客看全部；部门/技术组/部门级访客只看发给本单位。 */
    private List<RoutineTask> visibleRows(AuthContext.CurrentUser u) {
        Long orgId = scope.readOrgId(u);
        if (orgId == null) {
            return repo.findAllByOrderByIdAsc();
        }
        return repo.findByOrgIdInOrderByIdAsc(List.of(orgId));
    }

    private void assertVisible(RoutineTask t, AuthContext.CurrentUser u) {
        Long orgId = scope.readOrgId(u);
        if (orgId != null && !Objects.equals(t.getOrgId(), orgId)) {
            throw new BizException(BizException.FORBIDDEN, "无权查看该经常性工作");
        }
    }

    private String normalizeTab(String tab) {
        if (tab == null) {
            return "all";
        }
        String t = tab.trim().toLowerCase();
        return ("due".equals(t) || "done".equals(t)) ? t : "all";
    }

    /**
     * 增补 v2 §49.4：{@code enabled=1|0|all}，缺省 1（只列启用的）。
     *
     * <p>不传时默认 1 而不是 all —— 停用的事项是「已经不需要提示」的，
     * 默认列表里混进来会让「待完成」看上去永远做不完。要查停用的显式 {@code enabled=all}/{@code 0}。
     */
    private String normalizeEnabled(String enabled) {
        if (enabled == null) {
            return "1";
        }
        String e = enabled.trim().toLowerCase();
        if ("all".equals(e)) {
            return "all";
        }
        if ("0".equals(e) || "false".equals(e)) {
            return "0";
        }
        return "1";
    }

    // ==================== 建 / 改 / 删（中心、管理员） ====================

    @Transactional
    public Map<String, Object> create(Map<String, Object> body, AuthContext.CurrentUser u) {
        RoutineTask t = new RoutineTask();
        LocalDateTime now = LocalDateTime.now();
        t.setCreatedAt(now);
        t.setUpdatedAt(now);
        t.setDone(Boolean.FALSE);
        t.setEnabled(Boolean.TRUE);
        applyFields(t, body, true, u);
        repo.save(t);
        logService.write(u.userId(), u.username(), "ROUTINE_CREATE", "#" + t.getId(), t.getTitle());
        log.info("新增经常性工作 #{}「{}」周期 {} 规则 {} 约定 {}", t.getId(), t.getTitle(),
                t.getCycle(), t.getDueRule(), resolve(t, LocalDate.now()).dueAt);
        return view(t, now, u, orgNameMap(), userNameMap());
    }

    @Transactional
    public Map<String, Object> update(Long id, Map<String, Object> body, AuthContext.CurrentUser u) {
        RoutineTask t = mustGet(id);
        applyFields(t, body, false, u);
        t.setUpdatedAt(LocalDateTime.now());
        repo.save(t);
        logService.write(u.userId(), u.username(), "ROUTINE_UPDATE", "#" + id, t.getTitle());
        return view(t, LocalDateTime.now(), u, orgNameMap(), userNameMap());
    }

    @Transactional
    public Map<String, Object> delete(Long id, AuthContext.CurrentUser u) {
        RoutineTask t = mustGet(id);
        // 物理删除时把完成记录一并清掉，免得 routine_task_log 留孤儿行
        logRepo.deleteByTaskId(id);
        repo.delete(t);
        logService.write(u.userId(), u.username(), "ROUTINE_DELETE", "#" + id, t.getTitle());
        log.info("删除经常性工作 #{}「{}」", id, t.getTitle());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", id);
        data.put("deleted", true);
        return data;
    }

    /**
     * 「已完成」= **完成本周期**（增补 v2 §49.1/49.2），不是永久结束。
     *
     * <p>写 {@code last_done_at = now}、{@code next_from = 本次解析日期 + 1 天}，
     * {@code done} 列**保持 0**（不再用 done=1 表示结束），并追加一条 {@code routine_task_log}。
     * 返回的视图里 {@code notify} 已经消失，{@code dueDateResolved} 指向下一周期。
     *
     * <p>停用（{@code enabled=0}）的不受理，返回业务码 409。
     */
    @Transactional
    public Map<String, Object> done(Long id, AuthContext.CurrentUser u) {
        RoutineTask t = mustGet(id);
        if (Boolean.FALSE.equals(t.getEnabled())) {
            throw new BizException(BizException.CONFLICT, "该经常性工作已停用，无法标记完成");
        }
        boolean isReceiver = u.isUnit() && Objects.equals(t.getOrgId(), u.orgId());
        if (!u.isHq() && !isReceiver) {
            throw new BizException(BizException.FORBIDDEN, u.isUnit()
                    ? "本单位不是该事项的接收单位" : "无权限操作该经常性工作");
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDate cycleDate = resolve(t, now.toLocalDate()).date;
        if (cycleDate == null) {
            throw new BizException(BizException.BAD_REQUEST,
                    "该经常性工作没有可解析的约定日期，无法标记完成");
        }
        t.setLastDoneAt(now);
        // 旧列 done_at 继续写，便于老前端/导出取「最近完成时间」；done 保持 0
        t.setDoneAt(now);
        t.setNextFrom(cycleDate.plusDays(1));
        t.setUpdatedAt(now);
        repo.save(t);

        RoutineTaskLog record = new RoutineTaskLog();
        record.setTaskId(t.getId());
        record.setDueDate(cycleDate);
        record.setDoneAt(now);
        record.setDoneBy(u.username());
        record.setTitle(t.getTitle());
        logRepo.save(record);

        logService.write(u.userId(), u.username(), "ROUTINE_DONE", "#" + id, t.getTitle());
        log.info("经常性工作 #{}「{}」完成本周期 {}（{}），下次起算 {}", id, t.getTitle(),
                cycleDate, u.username(), t.getNextFrom());
        return view(t, now, u, orgNameMap(), userNameMap());
    }

    /** 增补 v2 §49.4：停用/启用（中心、管理员）。停用后不再提示，仍可物理删除。 */
    @Transactional
    public Map<String, Object> setEnabled(Long id, boolean enabled, AuthContext.CurrentUser u) {
        RoutineTask t = mustGet(id);
        LocalDateTime now = LocalDateTime.now();
        if (!Objects.equals(t.getEnabled(), Boolean.valueOf(enabled))) {
            t.setEnabled(enabled);
            t.setUpdatedAt(now);
            repo.save(t);
            logService.write(u.userId(), u.username(),
                    enabled ? "ROUTINE_ENABLE" : "ROUTINE_DISABLE", "#" + id, t.getTitle());
            log.info("经常性工作 #{}「{}」{}（{}）", id, t.getTitle(),
                    enabled ? "启用" : "停用", u.username());
        }
        return view(t, now, u, orgNameMap(), userNameMap());
    }

    /** 增补 v2 §49.3：最近完成记录（默认 5 条，最多 50）。 */
    @Transactional(readOnly = true)
    public Map<String, Object> logs(Long id, Integer limit, AuthContext.CurrentUser u) {
        RoutineTask t = mustGet(id);
        assertVisible(t, u);
        int n = limit == null ? LOG_LIMIT_DEFAULT : Math.min(LOG_LIMIT_MAX, Math.max(1, limit));
        List<RoutineTaskLog> rows = logRepo.findByTaskIdOrderByDoneAtDescIdDesc(id, PageRequest.of(0, n));
        List<Map<String, Object>> items = new ArrayList<>();
        for (RoutineTaskLog r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId());
            m.put("taskId", r.getTaskId());
            m.put("dueDate", r.getDueDate() == null ? null : r.getDueDate().format(DATE_FMT));
            m.put("doneAt", r.getDoneAt() == null ? null : r.getDoneAt().format(OUT_FMT));
            m.put("doneBy", r.getDoneBy());
            m.put("title", r.getTitle());
            items.add(m);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("taskId", id);
        data.put("title", t.getTitle());
        data.put("limit", n);
        data.put("total", items.size());
        data.put("items", items);
        return data;
    }

    // ==================== 字段装配 ====================

    private void applyFields(RoutineTask t, Map<String, Object> body, boolean creating,
                             AuthContext.CurrentUser u) {
        if (creating || has(body, "title")) {
            String title = Json.str(body, "title");
            if (title == null || title.isBlank()) {
                throw new BizException(BizException.BAD_REQUEST, "标题不能为空");
            }
            t.setTitle(title.trim().length() > 200 ? title.trim().substring(0, 200) : title.trim());
        }
        if (creating || has(body, "content")) {
            t.setContent(Json.str(body, "content"));
        }
        if (creating || has(body, "cycle")) {
            String cycle = Json.str(body, "cycle");
            if (cycle == null || cycle.isBlank()) {
                throw new BizException(BizException.BAD_REQUEST, "周期 cycle 不能为空");
            }
            String c = cycle.trim().toUpperCase();
            if (!LEAD_DAYS.containsKey(c)) {
                throw new BizException(BizException.BAD_REQUEST,
                        "周期 cycle 只能是 DAILY/WEEKLY/MONTHLY/QUARTERLY/HALFYEARLY/YEARLY，实际为："
                                + cycle);
            }
            t.setCycle(c);
        }
        // period 只对 DAILY 生效；其它周期一律置空
        if (RoutineTask.CYCLE_DAILY.equals(t.getCycle())) {
            if (creating || has(body, "period")) {
                String period = Json.str(body, "period");
                if (period == null || period.isBlank()) {
                    t.setPeriod(null);
                } else {
                    String p = period.trim().toUpperCase();
                    if (!PERIOD_TEXT.containsKey(p)) {
                        throw new BizException(BizException.BAD_REQUEST,
                                "DAILY 的 period 只能是 AM/PM/EVENING，实际为：" + period);
                    }
                    t.setPeriod(p);
                }
            }
        } else {
            t.setPeriod(null);
        }
        // 周期规则（增补 v2 §48.2）：DAILY 无规则；其它周期必须给本周期允许的规则。
        // 只在「新建 / 显式改周期 / 显式给规则」时强校验，免得改标题把存量旧记录（due_rule 为空）拦成 400
        boolean ruleTouched = creating || has(body, "cycle")
                || has(body, "dueRule", "due_rule");
        if (RoutineTask.CYCLE_DAILY.equals(t.getCycle())) {
            t.setDueRule(null);
        } else if (ruleTouched) {
            String raw = Json.str(body, "dueRule", "due_rule");
            String candidate = (raw == null || raw.isBlank()) ? t.getDueRule() : raw;
            if (candidate == null || candidate.isBlank()) {
                throw new BizException(BizException.BAD_REQUEST, "请选择周期规则");
            }
            String r = candidate.trim().toUpperCase();
            List<String> allowed = CYCLE_RULES.get(t.getCycle());
            if (allowed == null || !allowed.contains(r)) {
                throw new BizException(BizException.BAD_REQUEST,
                        "周期 " + t.getCycle() + " 的规则只能是 "
                                + (allowed == null ? "-" : String.join("/", allowed))
                                + "，实际为：" + candidate);
            }
            t.setDueRule(r);
        } else if (t.getDueRule() != null) {
            List<String> allowed = CYCLE_RULES.get(t.getCycle());
            if (allowed == null || !allowed.contains(t.getDueRule())) {
                throw new BizException(BizException.BAD_REQUEST, "请选择周期规则");
            }
        }
        if (creating || has(body, "dueDate")) {
            String raw = Json.str(body, "dueDate", "due_date");
            if (raw == null || raw.isBlank()) {
                // 有规则时不必手选日期：由规则解析（due_date 列 NOT NULL，末尾统一落一份快照）。
                // §49.5 起 DAILY 也不用手选：按「每天一次」滚动，日期由 anchor 推出，这里只落今天。
                if (t.getDueRule() != null) {
                    // 由规则解析，末尾统一落快照
                } else if (RoutineTask.CYCLE_DAILY.equals(t.getCycle())) {
                    t.setDueDate(LocalDate.now());
                } else {
                    throw new BizException(BizException.BAD_REQUEST, "约定日期 dueDate 不能为空");
                }
            } else {
                t.setDueDate(parseDate(raw));
            }
        }
        if (creating || has(body, "dueTime")) {
            String raw = Json.str(body, "dueTime", "due_time");
            t.setDueTime(raw == null || raw.isBlank() ? null : parseTime(raw));
        }
        if (creating || has(body, "orgId")) {
            Long orgId = Json.lng(body, "orgId", "org_id");
            if (orgId == null) {
                orgId = u.orgId();
            }
            if (orgId == null) {
                throw new BizException(BizException.BAD_REQUEST, "接收单位 orgId 不能为空");
            }
            t.setOrgId(orgId);
        }
        if (creating || has(body, "ownerUserId")) {
            Long owner = Json.lng(body, "ownerUserId", "owner_user_id");
            t.setOwnerUserId(owner == null ? u.userId() : owner);
        }
        // due_rule 非空时 due_date 由规则解析：列为 NOT NULL，落一份「创建时」快照，
        // 读取时再按今天重算（§48.3 每天自然滚动），所以快照不会成为对外口径
        if (t.getDueRule() != null) {
            t.setDueDate(resolveByRule(t.getCycle(), t.getDueRule(), LocalDate.now()));
        }
    }

    private static boolean has(Map<String, Object> body, String... keys) {
        if (body == null) {
            return false;
        }
        for (String k : keys) {
            if (body.containsKey(k)) {
                return true;
            }
        }
        return false;
    }

    private static LocalDate parseDate(String raw) {
        String s = raw.trim().replace('/', '-').replace('.', '-');
        if (s.length() > 10) {
            s = s.substring(0, 10);
        }
        try {
            return LocalDate.parse(s);
        } catch (RuntimeException e) {
            throw new BizException(BizException.BAD_REQUEST, "日期格式应为 yyyy-MM-dd，实际为：" + raw);
        }
    }

    private static LocalTime parseTime(String raw) {
        String s = raw.trim();
        try {
            if (s.length() == 5) {
                return LocalTime.parse(s + ":00");
            }
            if (s.length() > 8) {
                s = s.substring(0, 8);
            }
            return LocalTime.parse(s);
        } catch (RuntimeException e) {
            throw new BizException(BizException.BAD_REQUEST, "时间格式应为 HH:mm，实际为：" + raw);
        }
    }

    /** 一条经常性工作算出来的「下一次约定时间」三件套（增补 v2 §48.3）。 */
    private static final class Resolved {
        private final LocalDate date;
        private final LocalTime time;
        private final LocalDateTime dueAt;
        private final LocalDateTime notifyAt;

        private Resolved(LocalDate date, LocalTime time, LocalDateTime dueAt, LocalDateTime notifyAt) {
            this.date = date;
            this.time = time;
            this.dueAt = dueAt;
            this.notifyAt = notifyAt;
        }
    }

    /**
     * 解析一条工作的「本周期 / 下一周期」约定时间（增补 v2 §49.2，覆盖 §48.3）。
     *
     * <p>算法（与契约 49.2 一一对应）：
     * <ol>
     *   <li>{@code anchor = max(today, next_from 或 today)}</li>
     *   <li>有 {@code due_rule} → 从 anchor 起算第一个 {@code >= anchor} 且满足规则的日期</li>
     *   <li>解析出的日期 == today 且 {@code last_done_at} 也是 today → 再顺延一个周期
     *       （防止完成当天又提示）</li>
     *   <li>{@code due_rule} 为空 → DAILY 视为「每天一次」按 anchor 自然滚动；
     *       其余退回旧的 {@code due_date}（存量兼容，不迁移）</li>
     * </ol>
     * 时分一律取 {@code due_time}（DAILY 缺省按 period），{@code notifyAt = 约定时间 − 提前量}。
     */
    private static Resolved resolve(RoutineTask t, LocalDate today) {
        LocalTime time = t.getDueTime();
        if (time == null) {
            time = t.getPeriod() == null ? FALLBACK_TIME : PERIOD_DEFAULT_TIME.get(t.getPeriod());
        }
        if (time == null) {
            time = FALLBACK_TIME;
        }
        String rule = (t.getDueRule() == null || t.getDueRule().isBlank()) ? null : t.getDueRule().trim();
        LocalDate anchor = anchor(t, today);
        LocalDate date;
        if (rule != null) {
            date = resolveByRule(t.getCycle(), rule, anchor);
        } else if (RoutineTask.CYCLE_DAILY.equals(t.getCycle())) {
            // DAILY 每天一次：不读 due_date，按 anchor 滚动（§49.5 所有周期行为统一）
            date = anchor;
        } else {
            // 兼容路径：没有规则的存量数据仍以 due_date 为准
            date = t.getDueDate();
        }
        if (date != null && date.equals(today) && t.getLastDoneAt() != null
                && today.equals(t.getLastDoneAt().toLocalDate())) {
            date = (rule == null)
                    ? date.plusDays(1)
                    : resolveByRule(t.getCycle(), rule, date.plusDays(1));
        }
        if (date == null) {
            return new Resolved(null, time, null, null);
        }
        LocalDateTime due = LocalDateTime.of(date, time);
        Integer lead = LEAD_DAYS.get(t.getCycle());
        return new Resolved(date, time, due, due.minusDays(lead == null ? 0 : lead));
    }

    /**
     * 下次起算锚点（增补 v2 §49.2 第 1 步）：{@code max(today, next_from)}。
     * {@code next_from} 为空或已过期时就用今天。
     */
    private static LocalDate anchor(RoutineTask t, LocalDate today) {
        LocalDate nf = t.getNextFrom();
        return (nf == null || nf.isBefore(today)) ? today : nf;
    }

    /**
     * 由规则解析「从 {@code anchor} 起的第一个满足规则的日期」（增补 v2 §48.3，锚点化后服务 §49.2）。
     *
     * <p>解析出的日期 {@code >= anchor} 就用它，否则顺延一个周期：
     * 周三已过 → 下周三、本月 1 号已过 → 下月 1 号、本季已过 → 下一季度……
     */
    private static LocalDate resolveByRule(String cycle, String rule, LocalDate anchor) {
        if (anchor == null) {
            return null;
        }
        if (RoutineTask.CYCLE_WEEKLY.equals(cycle)) {
            // W1..W7 = ISO 周一..周日；本周该日已过（严格早于锚点）则顺延 7 天
            LocalDate d = anchor.with(DayOfWeek.of(Integer.parseInt(rule.substring(1))));
            return d.isBefore(anchor) ? d.plusWeeks(1) : d;
        }
        if (RoutineTask.CYCLE_MONTHLY.equals(cycle)) {
            LocalDate first = anchor.withDayOfMonth(1);
            LocalDate candidate = switch (rule) {
                case "M_START" -> first;
                case "M_MID" -> first.withDayOfMonth(15);
                default -> first.plusMonths(1).minusDays(1);   // M_END 本月最后一天
            };
            if (!candidate.isBefore(anchor)) {
                return candidate;
            }
            return switch (rule) {
                case "M_START" -> first.plusMonths(1);
                case "M_MID" -> first.plusMonths(1).withDayOfMonth(15);
                default -> first.plusMonths(2).minusDays(1);   // 下月最后一天
            };
        }
        if (RoutineTask.CYCLE_QUARTERLY.equals(cycle)) {
            int q = (anchor.getMonthValue() - 1) / 3;
            LocalDate qStart = LocalDate.of(anchor.getYear(), q * 3 + 1, 1);
            LocalDate qEnd = qStart.plusMonths(3).minusDays(1);
            if ("Q_START".equals(rule)) {
                return qStart.isBefore(anchor) ? qStart.plusMonths(3) : qStart;
            }
            return qEnd.isBefore(anchor) ? qStart.plusMonths(6).minusDays(1) : qEnd;
        }
        if (RoutineTask.CYCLE_HALFYEARLY.equals(cycle)) {
            LocalDate hStart = LocalDate.of(anchor.getYear(),
                    anchor.getMonthValue() <= 6 ? 1 : 7, 1);
            LocalDate hEnd = hStart.plusMonths(6).minusDays(1);
            if ("H_START".equals(rule)) {
                return hStart.isBefore(anchor) ? hStart.plusMonths(6) : hStart;
            }
            return hEnd.isBefore(anchor) ? hStart.plusMonths(12).minusDays(1) : hEnd;
        }
        // YEARLY：Y_START 1/1、Y_END 12/31；已过则明年
        LocalDate candidate = "Y_START".equals(rule)
                ? LocalDate.of(anchor.getYear(), 1, 1)
                : LocalDate.of(anchor.getYear(), 12, 31);
        return candidate.isBefore(anchor) ? candidate.plusYears(1) : candidate;
    }

    private Map<String, Object> view(RoutineTask t, LocalDateTime now, AuthContext.CurrentUser u,
                                     Map<Long, String> orgNames, Map<Long, String> userNames) {
        Resolved r = resolve(t, now.toLocalDate());
        boolean done = Boolean.TRUE.equals(t.getDone());
        boolean enabled = !Boolean.FALSE.equals(t.getEnabled());
        // 增补 v2 §49.2：notify = enabled && now >= notifyAt，与 done 列无关（done 不再表示结束）
        boolean prompting = enabled && r.notifyAt != null && !now.isBefore(r.notifyAt);
        // 增补 v2 §49.2 的简化判定：有过完成记录且当前不在提示态 = 本周期已完成
        boolean doneThisCycle = t.getLastDoneAt() != null && !prompting;

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.getId());
        m.put("orgId", t.getOrgId());
        m.put("orgName", orgNames.get(t.getOrgId()));
        m.put("title", t.getTitle());
        m.put("content", t.getContent());
        m.put("cycle", t.getCycle());
        m.put("cycleText", CYCLE_TEXT.getOrDefault(t.getCycle(), t.getCycle()));
        m.put("period", t.getPeriod());
        m.put("periodText", t.getPeriod() == null ? null : PERIOD_TEXT.get(t.getPeriod()));
        // §48.3：dueRule / 规则文案 / 解析出的具体日期，dueDate·dueAt·notifyAt 一律按解析结果给
        m.put("dueRule", t.getDueRule());
        m.put("dueRuleText", t.getDueRule() == null ? null : RULE_TEXT.get(t.getDueRule()));
        m.put("dueDateResolved", r.date == null ? null : r.date.format(DATE_FMT));
        m.put("dueTimeResolved", r.dueAt == null ? null : r.dueAt.format(DATETIME_FMT));
        m.put("dueDate", r.date == null ? null : r.date.format(DATE_FMT));
        m.put("dueTime", r.time == null ? null : r.time.format(TIME_FMT));
        m.put("dueAt", r.dueAt == null ? null : r.dueAt.format(DATETIME_FMT));
        m.put("notifyAt", r.notifyAt == null ? null : r.notifyAt.format(DATETIME_FMT));
        m.put("leadDays", LEAD_DAYS.getOrDefault(t.getCycle(), 0));
        m.put("notify", prompting);
        m.put("done", done);
        m.put("doneAt", t.getDoneAt() == null ? null : t.getDoneAt().format(OUT_FMT));
        // §49.2/49.3：本周期完成时间、下次起算锚点、启用状态、本周期是否已完成
        m.put("lastDoneAt", t.getLastDoneAt() == null ? null : t.getLastDoneAt().format(OUT_FMT));
        m.put("nextFrom", t.getNextFrom() == null ? null : t.getNextFrom().format(DATE_FMT));
        m.put("enabled", enabled);
        m.put("doneThisCycle", doneThisCycle);
        m.put("ownerUserId", t.getOwnerUserId());
        m.put("ownerName", t.getOwnerUserId() == null ? null : userNames.get(t.getOwnerUserId()));
        m.put("createdAt", t.getCreatedAt() == null ? null : t.getCreatedAt().format(OUT_FMT));
        m.put("updatedAt", t.getUpdatedAt() == null ? null : t.getUpdatedAt().format(OUT_FMT));
        m.put("canManage", u.isHq());
        m.put("canDone", enabled && !done
                && (u.isHq() || (u.isUnit() && Objects.equals(t.getOrgId(), u.orgId()))));
        return m;
    }

    private RoutineTask mustGet(Long id) {
        return repo.findById(id)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "经常性工作不存在：" + id));
    }

    private Map<Long, String> orgNameMap() {
        Map<Long, String> map = new HashMap<>();
        for (Org o : orgRepo.findAll()) {
            map.put(o.getId(), o.getName());
        }
        return map;
    }

    private Map<Long, String> userNameMap() {
        Map<Long, String> map = new HashMap<>();
        for (SysUser su : userRepo.findAll()) {
            String name = (su.getDisplayName() == null || su.getDisplayName().isBlank())
                    ? su.getUsername() : su.getDisplayName();
            map.put(su.getId(), name);
        }
        return map;
    }
}
