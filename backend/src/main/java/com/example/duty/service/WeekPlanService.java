package com.example.duty.service;

import com.example.duty.common.AuthContext;
import com.example.duty.common.BizException;
import com.example.duty.common.Json;
import com.example.duty.entity.Org;
import com.example.duty.entity.WeekPlan;
import com.example.duty.entity.WeekPlanItem;
import com.example.duty.entity.WeekPlanTemplate;
import com.example.duty.entity.WeekPlanTemplateItem;
import com.example.duty.repo.OrgRepository;
import com.example.duty.repo.WeekPlanItemRepository;
import com.example.duty.repo.WeekPlanRepository;
import com.example.duty.repo.WeekPlanTemplateItemRepository;
import com.example.duty.repo.WeekPlanTemplateRepository;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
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
 * 周工作安排。
 *
 * <p><b>权限</b>：{@code HQ}（中心）与 {@code DEPT}（一部/二部/技术组）都能用，
 * ADMIN 保持 403（开放范围）。
 * <p><b>归属</b>：只能操作自己账号名下的周与其行，越权一律 404。
 * <p><b>排序</b>：items 按 work_date 升序 → 上午在下午之前 → sort_no 升序。
 * <p><b>标题</b>：一律带年份（同年 {@code 2026年11月9日-11月15日}，
 * 跨年 {@code 2026年12月29日-2027年1月4日}），后缀用当前账号所属单位。
 */
@Service
public class WeekPlanService {

    private static final Logger log = LoggerFactory.getLogger(WeekPlanService.class);

    private static final String PERIOD_AM = "上午";
    private static final String PERIOD_PM = "下午";
    private static final int WEEK_DAYS = 6;
    private static final int CONTENT_MAX = 500;
    private static final int PERSON_MAX = 100;
    /** 整周备注上限（：varchar(2000)） */
    private static final int REMARK_MAX = 2000;
    /** 表头（：日期/星期 ｜ 时间 ｜ 主要内容 ｜ 人员） */
    private static final String[] EXPORT_HEADERS = {"日期/星期", "时间", "主要内容", "人员"};
    private static final String[] WEEKDAY_CN = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    /** 上午排下午之前（未知时段排最后） */
    private static final Comparator<String> PERIOD_ORDER = Comparator.comparingInt(p -> {
        if (PERIOD_AM.equals(p)) {
            return 0;
        }
        if (PERIOD_PM.equals(p)) {
            return 1;
        }
        return 2;
    });

    private static final Comparator<WeekPlanItem> ITEM_ORDER = Comparator
            .comparing(WeekPlanItem::getWorkDate, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(WeekPlanItem::getPeriod, Comparator.nullsLast(PERIOD_ORDER))
            .thenComparing(WeekPlanItem::getSortNo, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(WeekPlanItem::getId, Comparator.nullsLast(Comparator.naturalOrder()));

    /** 模板条目排序：周一→周日 → 上午在下午之前 → sort_no → id */
    private static final Comparator<WeekPlanTemplateItem> TEMPLATE_ITEM_ORDER = Comparator
            .comparing(WeekPlanTemplateItem::getWeekday, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(WeekPlanTemplateItem::getPeriod, Comparator.nullsLast(PERIOD_ORDER))
            .thenComparing(WeekPlanTemplateItem::getSortNo, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(WeekPlanTemplateItem::getId, Comparator.nullsLast(Comparator.naturalOrder()));

    private final WeekPlanRepository planRepo;
    private final WeekPlanItemRepository itemRepo;
    private final WeekPlanTemplateRepository templateRepo;
    private final WeekPlanTemplateItemRepository templateItemRepo;
    private final OrgRepository orgRepo;

    public WeekPlanService(WeekPlanRepository planRepo, WeekPlanItemRepository itemRepo,
                           WeekPlanTemplateRepository templateRepo,
                           WeekPlanTemplateItemRepository templateItemRepo,
                           OrgRepository orgRepo) {
        this.planRepo = planRepo;
        this.itemRepo = itemRepo;
        this.templateRepo = templateRepo;
        this.templateItemRepo = templateItemRepo;
        this.orgRepo = orgRepo;
    }

    // ==================== 权限 ====================

    /**
     * 周工作安排开放给 {@code HQ} 与 {@code DEPT}（中心、一部、二部、技术组），
     * 管理员保持 403。数据仍按 {@code owner_user_id} 隔离。
     */
    private AuthContext.CurrentUser requireTechRoom() {
        AuthContext.CurrentUser u = AuthContext.require();
        if (u.isAdmin()) {
            throw new BizException(BizException.FORBIDDEN, "管理员不能使用周工作安排");
        }
        if (!u.isCamp() && !u.isUnit() && !u.isVisitor()) {
            throw new BizException(BizException.FORBIDDEN, "当前账号不能使用周工作安排");
        }
        if (u.orgId() == null) {
            throw new BizException(BizException.FORBIDDEN, "当前账号未绑定单位，无法使用周工作安排");
        }
        return u;
    }

    // ==================== 周 ====================

    /** GET /api/week-plans：本人的周，按 week_start 倒序。 */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> list() {
        AuthContext.CurrentUser u = requireTechRoom();
        List<WeekPlan> plans = planRepo.findByOwnerUserIdOrderByIdDesc(u.userId());
        if (plans.isEmpty()) {
            return List.of();
        }
        Map<Long, Long> counts = new HashMap<>();
        List<Long> ids = plans.stream().map(WeekPlan::getId).toList();
        for (Object[] row : itemRepo.countByPlanIds(ids)) {
            counts.put(((Number) row[0]).longValue(), ((Number) row[1]).longValue());
        }
        List<Map<String, Object>> out = new ArrayList<>(plans.size());
        for (WeekPlan p : plans) {
            out.add(summary(p, counts.getOrDefault(p.getId(), 0L)));
        }
        return out;
    }

    /** GET /api/week-plans/{id}：一周 + 全部行（已排序）。 */
    @Transactional(readOnly = true)
    public Map<String, Object> detail(Long id) {
        AuthContext.CurrentUser u = requireTechRoom();
        WeekPlan plan = mustGetOwn(id, u);
        List<WeekPlanItem> items = new ArrayList<>(itemRepo.findByPlanId(plan.getId()));
        items.sort(ITEM_ORDER);
        Map<String, Object> m = summary(plan, items.size());
        List<Map<String, Object>> rows = new ArrayList<>(items.size());
        for (WeekPlanItem item : items) {
            rows.add(itemView(item));
        }
        m.put("items", rows);
        return m;
    }

    /** POST /api/week-plans{weekStart}：新建一周；weekStart 不在周一时归一化到该周周一。 */
    @Transactional
    public Map<String, Object> create(Map<String, Object> body) {
        AuthContext.CurrentUser u = requireTechRoom();
        LocalDate raw = parseDate(Json.str(body, "weekStart", "week_start"), LocalDate.now());
        LocalDate monday = raw.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        WeekPlan exists = planRepo.findByOwnerUserIdAndWeekStart(u.userId(), monday).orElse(null);
        if (exists != null) {
            throw new BizException(BizException.CONFLICT,
                    "该周工作安排已存在：#" + exists.getId() + "（" + monday + "）");
        }
        WeekPlan plan = new WeekPlan();
        plan.setOwnerUserId(u.userId());
        plan.setWeekStart(monday);
        plan.setCreatedAt(LocalDateTime.now());
        plan.setUpdatedAt(plan.getCreatedAt());
        planRepo.save(plan);
        log.info("账号 {} 新建周工作安排 #{} 周起始 {}", u.username(), plan.getId(), monday);
        return detail(plan.getId());
    }

    /** DELETE /api/week-plans/{id}：删周（级联删行）。 */
    @Transactional
    public Map<String, Object> delete(Long id) {
        AuthContext.CurrentUser u = requireTechRoom();
        WeekPlan plan = mustGetOwn(id, u);
        int rows = itemRepo.findByPlanId(plan.getId()).size();
        itemRepo.deleteByPlanId(plan.getId());
        planRepo.delete(plan);
        log.info("账号 {} 删除周工作安排 #{}（周起始 {}，级联删 {} 行）",
                u.username(), id, plan.getWeekStart(), rows);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", id);
        data.put("itemsDeleted", rows);
        return data;
    }

    /**
     * PUT /api/week-plans/{id}/remark：只改整周备注，不动行数据。
     *
     * <p>空串/纯空白 = 清空（落库 NULL，接口返回 {@code remark=null}）。
     * 权限与归属沿用周工作安排：非本人周一律 404。
     */
    @Transactional
    public Map<String, Object> updateRemark(Long id, Map<String, Object> body) {
        AuthContext.CurrentUser u = requireTechRoom();
        WeekPlan plan = mustGetOwn(id, u);
        String remark = clip(Json.str(body, "remark"), REMARK_MAX);
        plan.setRemark(remark == null || remark.isBlank() ? null : remark);
        plan.setUpdatedAt(LocalDateTime.now());
        planRepo.save(plan);
        log.info("账号 {} 更新周工作安排 #{} 备注（{} 字）",
                u.username(), id, plan.getRemark() == null ? 0 : plan.getRemark().length());
        return detail(id);
    }

    // ==================== 行 ====================
    /**
     * POST /api/week-plans/{id}/items：加一行。
     *
     * <p><b>缺陷修复</b>：返回**新建行本身**（{@code id / planId / sortNo /
     * workDate / period / content / person}），不再返回整周详情。此前返回 {@code detail(planId)}，
     * 其 {@code data.id} 是**周的 id**，前端把它写成 {@code row.id} 后：
     * 该 id 无对应行 → PUT 404，内容从未入库（数据消失）；恰好命中别的周的行 → 改到别人那条（串行）。
     */
    @Transactional
    public Map<String, Object> addItem(Long planId, Map<String, Object> body) {
        AuthContext.CurrentUser u = requireTechRoom();
        WeekPlan plan = mustGetOwn(planId, u);
        WeekPlanItem item = new WeekPlanItem();
        item.setPlanId(plan.getId());
        applyItem(item, body, plan);
        itemRepo.save(item);
        touch(plan);
        return itemView(item);
    }

    /** PUT /api/week-plan-items/{itemId}：改一行（只改传入的字段）。 */
    @Transactional
    public Map<String, Object> updateItem(Long itemId, Map<String, Object> body) {
        AuthContext.CurrentUser u = requireTechRoom();
        WeekPlanItem item = mustGetOwnItem(itemId, u);
        WeekPlan plan = planRepo.findById(item.getPlanId())
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "周工作安排不存在：" + item.getPlanId()));
        applyItem(item, body, plan);
        itemRepo.save(item);
        touch(plan);
        return detail(plan.getId());
    }

    /** DELETE /api/week-plan-items/{itemId}：删一行。 */
    @Transactional
    public Map<String, Object> deleteItem(Long itemId) {
        AuthContext.CurrentUser u = requireTechRoom();
        WeekPlanItem item = mustGetOwnItem(itemId, u);
        Long planId = item.getPlanId();
        itemRepo.delete(item);
        planRepo.findById(planId).ifPresent(this::touch);
        return detail(planId);
    }

    // ==================== 模板 ====================

    /** GET /api/week-plan-templates/mine：本单位的模板；没有就自动建一条空的（幂等）。 */
    @Transactional
    public Map<String, Object> template() {
        AuthContext.CurrentUser u = requireTechRoom();
        return templateView(ownTemplate(u));
    }

    /** POST /api/week-plan-templates/items：给本单位模板加一条，返回该条。 */
    @Transactional
    public Map<String, Object> addTemplateItem(Map<String, Object> body) {
        AuthContext.CurrentUser u = requireTechRoom();
        WeekPlanTemplate tpl = ownTemplate(u);
        WeekPlanTemplateItem item = new WeekPlanTemplateItem();
        item.setTemplateId(tpl.getId());
        applyTemplateItem(item, body);
        templateItemRepo.save(item);
        touchTemplate(tpl);
        log.info("账号 {} 新增周计划模板条目 #{}（周{} {} {}）", u.username(), item.getId(),
                item.getWeekday(), item.getPeriod(), item.getContent());
        return templateItemView(item);
    }

    /** PUT /api/week-plan-templates/items/{id}：改一条（只改传入的字段），返回该条。 */
    @Transactional
    public Map<String, Object> updateTemplateItem(Long itemId, Map<String, Object> body) {
        AuthContext.CurrentUser u = requireTechRoom();
        WeekPlanTemplateItem item = mustGetOwnTemplateItem(itemId, ownTemplate(u));
        applyTemplateItem(item, body);
        templateItemRepo.save(item);
        templateRepo.findById(item.getTemplateId()).ifPresent(this::touchTemplate);
        return templateItemView(item);
    }

    /** DELETE /api/week-plan-templates/items/{id}：删一条，返回删除后的模板。 */
    @Transactional
    public Map<String, Object> deleteTemplateItem(Long itemId) {
        AuthContext.CurrentUser u = requireTechRoom();
        WeekPlanTemplate tpl = ownTemplate(u);
        WeekPlanTemplateItem item = mustGetOwnTemplateItem(itemId, tpl);
        templateItemRepo.delete(item);
        touchTemplate(tpl);
        log.info("账号 {} 删除周计划模板条目 #{}（周{} {} {}）", u.username(), itemId,
                item.getWeekday(), item.getPeriod(), item.getContent());
        return templateView(tpl);
    }

    /**
     * POST /api/week-plans/{id}/apply-template：把本单位模板套到该周。
     *
     * <p><b>日期映射</b>：模板 {@code weekday} 1..7 → {@code weekStart + (weekday-1)} 天
     * （周一 = weekStart，周二 = +1 … 周日 = +6），{@code period} 原样使用。
     * <p><b>去重</b>：同一天同一时段内若已存在 {@code content} 完全相同的条目则跳过；
     * 本次循环里刚插入的行同样计入，因此连点两次第二次 {@code inserted=0}。
     * <p><b>排序</b>：{@code sort_no} 接着该格（日期 × 时段）现有最大值往后排。
     */
    @Transactional
    public Map<String, Object> applyTemplate(Long planId) {
        AuthContext.CurrentUser u = requireTechRoom();
        WeekPlan plan = mustGetOwn(planId, u);
        WeekPlanTemplate tpl = ownTemplate(u);
        List<WeekPlanTemplateItem> tplItems = new ArrayList<>(templateItemRepo.findByTemplateId(tpl.getId()));
        tplItems.sort(TEMPLATE_ITEM_ORDER);
        // 该周现有条目：按「日期|时段」归组，记已占用的 content 与该格当前最大 sort_no
        Map<String, Set<String>> seen = new HashMap<>();
        Map<String, Integer> maxSort = new HashMap<>();
        for (WeekPlanItem e : itemRepo.findByPlanId(plan.getId())) {
            if (e.getWorkDate() == null || e.getPeriod() == null) {
                continue;
            }
            String cell = cellKey(e.getWorkDate(), e.getPeriod());
            seen.computeIfAbsent(cell, k -> new HashSet<>()).add(contentKey(e.getContent()));
            if (e.getSortNo() != null) {
                maxSort.merge(cell, e.getSortNo(), Math::max);
            }
        }
        int inserted = 0;
        int skipped = 0;
        for (WeekPlanTemplateItem t : tplItems) {
            Integer weekday = t.getWeekday();
            String content = contentKey(t.getContent());
            if (weekday == null || weekday < 1 || weekday > 7 || content.isEmpty()) {
                // 库里若有残缺数据（weekday 越界 / 内容为空）不落库，计入 skipped
                skipped++;
                continue;
            }
            LocalDate day = plan.getWeekStart().plusDays(weekday - 1L);
            String period = t.getPeriod() == null ? PERIOD_AM : t.getPeriod();
            String cell = cellKey(day, period);
            if (!seen.computeIfAbsent(cell, k -> new HashSet<>()).add(content)) {
                skipped++;
                continue;
            }
            WeekPlanItem item = new WeekPlanItem();
            item.setPlanId(plan.getId());
            item.setWorkDate(day);
            item.setPeriod(period);
            item.setContent(content);
            item.setPerson(t.getPerson());
            item.setSortNo(maxSort.merge(cell, 1, Integer::sum));
            itemRepo.save(item);
            inserted++;
        }
        if (inserted > 0) {
            touch(plan);
        }
        log.info("账号 {} 套用周计划模板 #{} 到周 #{}：插入 {} 条，跳过 {} 条",
                u.username(), tpl.getId(), plan.getId(), inserted, skipped);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("inserted", inserted);
        data.put("skipped", skipped);
        data.put("weekId", plan.getId());
        return data;
    }

    /** 本单位模板；没有就建一条空的。 */
    private WeekPlanTemplate ownTemplate(AuthContext.CurrentUser u) {
        Long orgId = u.orgId();
        return templateRepo.findByOrgId(orgId).orElseGet(() -> createTemplate(orgId));
    }

    /**
     * 建空模板。并发下两个请求可能同时「先查再建」，由 {@code org_id} 唯一约束兜底：
     * 落库失败的那个直接 409 让前端重试（重试时第一条已存在，走「先查」分支），
     * 绝不建出两条。
     */
    private WeekPlanTemplate createTemplate(Long orgId) {
        WeekPlanTemplate tpl = new WeekPlanTemplate();
        tpl.setOrgId(orgId);
        tpl.setCreatedAt(LocalDateTime.now());
        tpl.setUpdatedAt(tpl.getCreatedAt());
        try {
            return templateRepo.saveAndFlush(tpl);
        } catch (DataIntegrityViolationException e) {
            log.warn("单位 {} 的周计划模板并发创建冲突（org_id 唯一约束），要求重试", orgId);
            throw new BizException(BizException.CONFLICT, "模板正在被并发创建，请重试");
        }
    }

    /** 条目必须属于本单位模板；否则按「不存在」处理（404），不泄露是否存在。 */
    private WeekPlanTemplateItem mustGetOwnTemplateItem(Long itemId, WeekPlanTemplate tpl) {
        return templateItemRepo.findByIdAndTemplateId(itemId, tpl.getId())
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "模板条目不存在：" + itemId));
    }

    private void touchTemplate(WeekPlanTemplate tpl) {
        tpl.setUpdatedAt(LocalDateTime.now());
        templateRepo.save(tpl);
    }

    /** 模板条目字段读取与校验（新增/修改共用，只覆盖 body 里出现的字段）。 */
    private void applyTemplateItem(WeekPlanTemplateItem item, Map<String, Object> body) {
        Map<String, Object> form = body == null ? Map.of() : body;
        if (item.getId() == null || form.containsKey("weekday")) {
            Integer weekday = Json.integer(form, "weekday");
            if (weekday == null) {
                throw new BizException(BizException.BAD_REQUEST,
                        "星期（weekday）不能为空，取值 1-7（1=周一 … 7=周日）");
            }
            if (weekday < 1 || weekday > 7) {
                throw new BizException(BizException.BAD_REQUEST,
                        "星期（weekday）只能是 1-7（1=周一 … 7=周日），实际为：" + weekday);
            }
            item.setWeekday(weekday);
        }
        if (item.getId() == null || form.containsKey("period")) {
            item.setPeriod(parsePeriod(Json.str(form, "period")));
        }
        if (item.getId() == null || form.containsKey("content")) {
            String content = contentKey(Json.str(form, "content"));
            if (content.isEmpty()) {
                throw new BizException(BizException.BAD_REQUEST, "内容（content）不能为空");
            }
            if (content.length() > CONTENT_MAX) {
                throw new BizException(BizException.BAD_REQUEST,
                        "内容（content）最多 " + CONTENT_MAX + " 字，实际 " + content.length() + " 字");
            }
            item.setContent(content);
        }
        if (item.getId() == null || form.containsKey("person")) {
            item.setPerson(clip(Json.str(form, "person"), PERSON_MAX));
        }
        if (form.containsKey("sortNo") || form.containsKey("sort_no")) {
            item.setSortNo(Json.integer(form, "sortNo", "sort_no"));
        } else if (item.getSortNo() == null) {
            item.setSortNo(nextTemplateSortNo(item));
        }
    }

    /** 同一模板、同一天同一时段内的排序号：追加到末尾。 */
    private int nextTemplateSortNo(WeekPlanTemplateItem item) {
        if (item.getTemplateId() == null) {
            return 1;
        }
        int max = 0;
        for (WeekPlanTemplateItem other : templateItemRepo.findByTemplateId(item.getTemplateId())) {
            if (Objects.equals(other.getWeekday(), item.getWeekday())
                    && Objects.equals(other.getPeriod(), item.getPeriod())
                    && !Objects.equals(other.getId(), item.getId())
                    && other.getSortNo() != null) {
                max = Math.max(max, other.getSortNo());
            }
        }
        return max + 1;
    }

    /** 去重/排序分格键：一天一个时段一格。 */
    private static String cellKey(LocalDate day, String period) {
        return day + "|" + period;
    }

    /** 去重口径：content 完全一致（trim 后比较，尾随空格不算区别）。 */
    private static String contentKey(String content) {
        return content == null ? "" : content.trim();
    }

    private Map<String, Object> templateView(WeekPlanTemplate tpl) {
        List<WeekPlanTemplateItem> items = new ArrayList<>(templateItemRepo.findByTemplateId(tpl.getId()));
        items.sort(TEMPLATE_ITEM_ORDER);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", tpl.getId());
        m.put("orgId", tpl.getOrgId());
        List<Map<String, Object>> rows = new ArrayList<>(items.size());
        for (WeekPlanTemplateItem item : items) {
            rows.add(templateItemView(item));
        }
        m.put("items", rows);
        return m;
    }

    private Map<String, Object> templateItemView(WeekPlanTemplateItem item) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", item.getId());
        m.put("weekday", item.getWeekday());
        m.put("period", item.getPeriod());
        m.put("content", item.getContent());
        m.put("person", item.getPerson());
        m.put("sortNo", item.getSortNo());
        return m;
    }

    // ==================== 内部 ====================

    private WeekPlan mustGetOwn(Long id, AuthContext.CurrentUser u) {
        return planRepo.findByIdAndOwnerUserId(id, u.userId())
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "周工作安排不存在：" + id));
    }

    private WeekPlanItem mustGetOwnItem(Long itemId, AuthContext.CurrentUser u) {
        WeekPlanItem item = itemRepo.findById(itemId)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "安排行不存在：" + itemId));
        // 越权：行所属周不是自己的 → 404，不泄露是否存在
        if (planRepo.findByIdAndOwnerUserId(item.getPlanId(), u.userId()).isEmpty()) {
            throw new BizException(BizException.NOT_FOUND, "安排行不存在：" + itemId);
        }
        return item;
    }

    private void touch(WeekPlan plan) {
        plan.setUpdatedAt(LocalDateTime.now());
        planRepo.save(plan);
    }

    /** 字段读取与校验（新增/修改共用，只覆盖 body 里出现的字段）。 */
    private void applyItem(WeekPlanItem item, Map<String, Object> body, WeekPlan plan) {
        if (item.getId() == null || body.containsKey("workDate") || body.containsKey("work_date")) {
            String raw = Json.str(body, "workDate", "work_date");
            item.setWorkDate(raw == null || raw.isBlank() ? plan.getWeekStart() : parseDate(raw, plan.getWeekStart()));
        }
        if (item.getId() == null || body.containsKey("period")) {
            item.setPeriod(parsePeriod(Json.str(body, "period")));
        }
        if (item.getId() == null || body.containsKey("content")) {
            item.setContent(clip(Json.str(body, "content"), CONTENT_MAX));
        }
        if (item.getId() == null || body.containsKey("person")) {
            item.setPerson(clip(Json.str(body, "person"), PERSON_MAX));
        }
        if (body.containsKey("sortNo") || body.containsKey("sort_no")) {
            item.setSortNo(Json.integer(body, "sortNo", "sort_no"));
        } else if (item.getSortNo() == null) {
            item.setSortNo(nextSortNo(item));
        }
    }

    /** 同一天同一时段内的排序号：追加到末尾。 */
    private int nextSortNo(WeekPlanItem item) {
        if (item.getPlanId() == null) {
            return 1;
        }
        int max = 0;
        for (WeekPlanItem other : itemRepo.findByPlanId(item.getPlanId())) {
            if (Objects.equals(other.getWorkDate(), item.getWorkDate())
                    && Objects.equals(other.getPeriod(), item.getPeriod())
                    && !Objects.equals(other.getId(), item.getId())
                    && other.getSortNo() != null) {
                max = Math.max(max, other.getSortNo());
            }
        }
        return max + 1;
    }

    private String parsePeriod(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BizException(BizException.BAD_REQUEST, "时段（period）不能为空，只能是 上午 / 下午");
        }
        String p = raw.trim();
        if (PERIOD_AM.equals(p) || "AM".equalsIgnoreCase(p) || "早上".equals(p)) {
            return PERIOD_AM;
        }
        if (PERIOD_PM.equals(p) || "PM".equalsIgnoreCase(p) || "中午".equals(p)) {
            return PERIOD_PM;
        }
        throw new BizException(BizException.BAD_REQUEST, "时段只能是 上午 / 下午，实际为：" + raw);
    }

    private static String clip(String raw, int max) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static LocalDate parseDate(String raw, LocalDate def) {
        if (raw == null || raw.isBlank()) {
            return def;
        }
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

    private Map<String, Object> summary(WeekPlan p, long itemCount) {
        return summary(p, itemCount, orgNameOf(AuthContext.require().orgId()));
    }

    private Map<String, Object> summary(WeekPlan p, long itemCount, String orgName) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId());
        m.put("weekStart", p.getWeekStart() == null ? null : p.getWeekStart().toString());
        m.put("weekEnd", p.getWeekStart() == null ? null : p.getWeekStart().plusDays(WEEK_DAYS).toString());
        String weekTitle = weekTitle(p.getWeekStart());
        m.put("weekTitle", weekTitle);
        // 折叠标题/页面标题：日期段（带年份）+ 空格 + 周工作安排
        m.put("title", weekTitle == null ? "周工作安排" : weekTitle + " 周工作安排");
        m.put("orgName", orgName);
        m.put("itemCount", itemCount);
        // 每周备注：list 与 detail 都要返回，无备注为 null
        m.put("remark", p.getRemark());
        return m;
    }

    /**
     * 带年份的周标题。
     * <p>同年：{@code 2026年11月9日-11月15日}；跨年：{@code 2026年12月29日-2027年1月4日}。
     */
    static String weekTitle(LocalDate weekStart) {
        if (weekStart == null) {
            return null;
        }
        LocalDate end = weekStart.plusDays(WEEK_DAYS);
        StringBuilder sb = new StringBuilder();
        sb.append(weekStart.getYear()).append('年')
                .append(weekStart.getMonthValue()).append('月').append(weekStart.getDayOfMonth())
                .append('日').append('-');
        if (end.getYear() != weekStart.getYear()) {
            sb.append(end.getYear()).append('年');
        }
        sb.append(end.getMonthValue()).append('月').append(end.getDayOfMonth()).append('日');
        return sb.toString();
    }

    private String orgNameOf(Long orgId) {
        return orgId == null ? null : orgRepo.findById(orgId).map(Org::getName).orElse(null);
    }

    // ==================== 导出 .xlsx ====================

    /** 导出结果：文件名 + 二进制。文件名 = {@code <weekTitle><单位名>周工作安排.xlsx}。 */
    public record ExportFile(String fileName, byte[] bytes) {
    }

    /**
     * 导出某周为 .xlsx：表头 {@code 日期/星期 ｜ 时间 ｜ 主要内容 ｜ 人员}，按当前顺序逐行；
     * 内容与人员都为空的时段不输出。
     */
    @Transactional(readOnly = true)
    public ExportFile export(Long id) {
        AuthContext.CurrentUser u = requireTechRoom();
        WeekPlan plan = mustGetOwn(id, u);
        String org = orgNameOf(u.orgId());
        String title = weekTitle(plan.getWeekStart());
        String fileName = (title == null ? "周" : title) + (org == null ? "" : org) + "周工作安排.xlsx";
        return buildBook(List.of(plan), fileName);
    }

    // ==================== 导出三选项 ====================

    /** 导出选中若干周：一个 xlsx，每周一个 sheet（-1）。 */
    @Transactional(readOnly = true)
    public ExportFile exportSelected(List<Long> ids) {
        AuthContext.CurrentUser u = requireTechRoom();
        if (ids == null || ids.isEmpty()) {
            throw new BizException(BizException.BAD_REQUEST, "请选择要导出的周（ids 不能为空）");
        }
        List<WeekPlan> plans = new ArrayList<>();
        for (Long id : ids) {
            if (id == null) {
                continue;
            }
            // 越权/不存在的 id 静默跳过，最后按实际命中数判定
            planRepo.findByIdAndOwnerUserId(id, u.userId()).ifPresent(plans::add);
        }
        if (plans.isEmpty()) {
            throw new BizException(BizException.BAD_REQUEST, "没有可导出的周");
        }
        return buildBook(plans, "周工作安排-选中" + plans.size() + "周.xlsx");
    }

    /** 导出当前账号全部周（-2）。 */
    @Transactional(readOnly = true)
    public ExportFile exportAll() {
        AuthContext.CurrentUser u = requireTechRoom();
        List<WeekPlan> plans = planRepo.findByOwnerUserIdOrderByIdDesc(u.userId());
        if (plans.isEmpty()) {
            throw new BizException(BizException.BAD_REQUEST, "没有可导出的周");
        }
        return buildBook(plans, "周工作安排-全部.xlsx");
    }

    /** 按日期范围导出：凡与 [from,to] **有交集**的周（-3）。 */
    @Transactional(readOnly = true)
    public ExportFile exportRange(String fromRaw, String toRaw) {
        AuthContext.CurrentUser u = requireTechRoom();
        if (fromRaw == null || fromRaw.isBlank() || toRaw == null || toRaw.isBlank()) {
            throw new BizException(BizException.BAD_REQUEST, "日期范围不能为空（from / to 均需 yyyy-MM-dd）");
        }
        LocalDate from = parseDate(fromRaw, null);
        LocalDate to = parseDate(toRaw, null);
        if (from.isAfter(to)) {
            throw new BizException(BizException.BAD_REQUEST,
                    "开始日期不能晚于结束日期：" + from + " > " + to);
        }
        List<WeekPlan> plans = new ArrayList<>();
        for (WeekPlan p : planRepo.findByOwnerUserIdOrderByIdDesc(u.userId())) {
            LocalDate ws = p.getWeekStart();
            if (ws == null) {
                continue;
            }
            LocalDate we = ws.plusDays(WEEK_DAYS);
            // [ws, we] 与 [from, to] 有交集
            if (!ws.isAfter(to) && !we.isBefore(from)) {
                plans.add(p);
            }
        }
        if (plans.isEmpty()) {
            throw new BizException(BizException.BAD_REQUEST, "没有可导出的周");
        }
        return buildBook(plans, "周工作安排-" + from + "至" + to + ".xlsx");
    }

    /** sheet 名上限（Excel 限制） */
    private static final int SHEET_NAME_MAX = 31;

    /** 多个周 → 一个 xlsx，每周一个 sheet（按 weekStart 升序，sheet 名 = weekTitle）。 */
    private ExportFile buildBook(List<WeekPlan> plans, String fileName) {
        List<WeekPlan> sorted = new ArrayList<>(plans);
        sorted.sort(Comparator.comparing(WeekPlan::getWeekStart,
                        Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(WeekPlan::getId, Comparator.nullsLast(Comparator.naturalOrder())));
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var headerStyle = wb.createCellStyle();
            var font = wb.createFont();
            font.setBold(true);
            headerStyle.setFont(font);
            headerStyle.setAlignment(HorizontalAlignment.CENTER);
            Set<String> used = new LinkedHashSet<>();
            int index = 0;
            int totalRows = 0;
            for (WeekPlan p : sorted) {
                List<WeekPlanItem> items = new ArrayList<>(itemRepo.findByPlanId(p.getId()));
                items.sort(ITEM_ORDER);
                String name = sheetName(weekTitle(p.getWeekStart()), ++index, used);
                totalRows += writeSheet(wb.createSheet(name), items, headerStyle);
                log.info("导出周工作安排 #{} → sheet「{}」{} 行", p.getId(), name, totalRows);
            }
            wb.write(out);
            log.info("导出周工作安排：{} 个 sheet / {} 行（{}）", sorted.size(), totalRows, fileName);
            return new ExportFile(fileName, out.toByteArray());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 一个 sheet 的内容，返回写出的数据行数。 */
    private int writeSheet(org.apache.poi.ss.usermodel.Sheet sheet, List<WeekPlanItem> items,
                           org.apache.poi.ss.usermodel.CellStyle headerStyle) {
        var header = sheet.createRow(0);
        for (int c = 0; c < EXPORT_HEADERS.length; c++) {
            var cell = header.createCell(c);
            cell.setCellValue(EXPORT_HEADERS[c]);
            cell.setCellStyle(headerStyle);
        }
        int rowNo = 1;
        for (WeekPlanItem item : items) {
            boolean empty = (item.getContent() == null || item.getContent().isBlank())
                    && (item.getPerson() == null || item.getPerson().isBlank());
            if (empty) {
                continue;
            }
            var row = sheet.createRow(rowNo++);
            row.createCell(0).setCellValue(dayLabel(item.getWorkDate()));
            row.createCell(1).setCellValue(item.getPeriod() == null ? "" : item.getPeriod());
            row.createCell(2).setCellValue(item.getContent() == null ? "" : item.getContent());
            row.createCell(3).setCellValue(item.getPerson() == null ? "" : item.getPerson());
        }
        sheet.setColumnWidth(0, 18 * 256);
        sheet.setColumnWidth(1, 8 * 256);
        sheet.setColumnWidth(2, 60 * 256);
        sheet.setColumnWidth(3, 16 * 256);
        return rowNo - 1;
    }

    /**
     * sheet 名：{@code weekTitle}，超 31 字符截断；同名（极端情况）追加 (2)、(3) 区分。
     * 非法字符交给 POI 的 {@code createSafeSheetName} 处理。
     */
    private static String sheetName(String title, int index, Set<String> used) {
        String base = (title == null || title.isBlank()) ? ("第" + index + "周") : title.trim();
        if (base.length() > SHEET_NAME_MAX) {
            base = base.substring(0, SHEET_NAME_MAX);
        }
        base = org.apache.poi.ss.util.WorkbookUtil.createSafeSheetName(base);
        if (base.length() > SHEET_NAME_MAX) {
            base = base.substring(0, SHEET_NAME_MAX);
        }
        String name = base;
        int n = 2;
        while (!used.add(name)) {
            String suffix = "(" + n++ + ")";
            String head = base.length() + suffix.length() > SHEET_NAME_MAX
                    ? base.substring(0, SHEET_NAME_MAX - suffix.length())
                    : base;
            name = head + suffix;
        }
        return name;
    }

    /** 日期/星期列：{@code 11月9日 周一}（同年省略年份，跨年带上年份）。 */
    private static String dayLabel(LocalDate day) {
        if (day == null) {
            return "";
        }
        String base = day.getYear() == LocalDate.now().getYear()
                ? day.getMonthValue() + "月" + day.getDayOfMonth() + "日"
                : day.getYear() + "年" + day.getMonthValue() + "月" + day.getDayOfMonth() + "日";
        return base + " " + WEEKDAY_CN[day.getDayOfWeek().getValue() - 1];
    }

    // ==================== 行视图 ====================

    private Map<String, Object> itemView(WeekPlanItem item) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", item.getId());
        m.put("planId", item.getPlanId());
        m.put("workDate", item.getWorkDate() == null ? null : item.getWorkDate().toString());
        m.put("period", item.getPeriod());
        m.put("content", item.getContent());
        m.put("person", item.getPerson());
        m.put("sortNo", item.getSortNo());
        return m;
    }
}
