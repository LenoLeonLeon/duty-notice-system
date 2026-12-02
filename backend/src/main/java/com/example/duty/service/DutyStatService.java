package com.example.duty.service;

import com.example.duty.common.AuthContext;
import com.example.duty.common.BizException;
import com.example.duty.common.Json;
import com.example.duty.entity.DutyStat;
import com.example.duty.entity.Org;
import com.example.duty.entity.SysUser;
import com.example.duty.repo.DutyStatRepository;
import com.example.duty.repo.OrgRepository;
import com.example.duty.repo.SysUserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 公共勤务统计（增补 v2 §25.3）。
 *
 * <p><b>共享表</b>：所有账号都能看到全部行；<b>改/删仅限录入人</b>（{@code owner_user_id}），
 * 越权一律返回 {@code code=403}。
 */
@Service
public class DutyStatService {

    private static final Logger log = LoggerFactory.getLogger(DutyStatService.class);

    /** 单位（选择项） */
    private static final Set<String> UNITS = Set.of("一部", "二部", "技术组", "中心");
    /** 类型（选择项） */
    private static final Set<String> DUTY_TYPES = Set.of("纪律监督员", "文体教员", "大型勤务", "小型勤务");

    private static final int PERSON_MAX = 100;
    private static final int TIME_MAX = 100;
    private static final int NOTE_MAX = 500;
    /** 录入单位上限，与 {@code duty_stat.entry_unit varchar(40)} 对齐 */
    private static final int ENTRY_UNIT_MAX = 40;
    /** §27.3 录入时间格式 */
    private static final DateTimeFormatter ENTRY_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final DutyStatRepository statRepo;
    private final SysUserRepository userRepo;
    private final OrgRepository orgRepo;

    public DutyStatService(DutyStatRepository statRepo, SysUserRepository userRepo, OrgRepository orgRepo) {
        this.statRepo = statRepo;
        this.userRepo = userRepo;
        this.orgRepo = orgRepo;
    }

    // ==================== 列表 ====================

    /**
     * GET /api/duty-stats：返回全部行（所有账号可见全部）。
     *
     * @param keyword 标题类模糊匹配（person / timeText / note / unit / dutyType / ownerName）
     * @param unit    单位筛选（精确）
     * @param dutyType 类型筛选（精确）
     * @param sort    排序字段，白名单：id/unit/dutyType/person/timeText/note/ownerName/createdAt/updatedAt
     * @param order   asc / desc（缺省 desc）
     */
    @Transactional(readOnly = true)
    public Map<String, Object> list(String keyword, String unit, String dutyType, String sort,
                                    String order) {
        AuthContext.require();
        List<DutyStat> rows = statRepo.findAllByOrderByIdDesc();
        String kw = keyword == null ? null : keyword.trim().toLowerCase();
        List<DutyStat> filtered = new ArrayList<>();
        for (DutyStat s : rows) {
            if (!blank(unit) && !unit.trim().equals(s.getUnit())) {
                continue;
            }
            if (!blank(dutyType) && !dutyType.trim().equals(s.getDutyType())) {
                continue;
            }
            if (kw != null && !kw.isEmpty() && !matchKeyword(s, kw)) {
                continue;
            }
            filtered.add(s);
        }
        filtered.sort(comparator(sort, order));

        List<Map<String, Object>> items = new ArrayList<>(filtered.size());
        Map<String, Integer> byUnit = new LinkedHashMap<>();
        Map<String, Integer> byType = new LinkedHashMap<>();
        for (DutyStat s : filtered) {
            items.add(view(s));
            byUnit.merge(nullToBlank(s.getUnit()), 1, Integer::sum);
            byType.merge(nullToBlank(s.getDutyType()), 1, Integer::sum);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("total", items.size());
        data.put("items", items);
        // 前端统计（按单位计数、按类型计数）
        data.put("byUnit", byUnit);
        data.put("byType", byType);
        return data;
    }

    private boolean matchKeyword(DutyStat s, String kw) {
        return contains(s.getPerson(), kw) || contains(s.getTimeText(), kw) || contains(s.getNote(), kw)
                || contains(s.getUnit(), kw) || contains(s.getDutyType(), kw)
                || contains(s.getOwnerName(), kw);
    }

    private static boolean contains(String field, String kw) {
        return field != null && field.toLowerCase().contains(kw);
    }

    private Comparator<DutyStat> comparator(String sort, String order) {
        boolean asc = "asc".equalsIgnoreCase(order);
        Comparator<DutyStat> cmp = switch (sort == null ? "" : sort.trim()) {
            case "unit" -> Comparator.comparing(DutyStat::getUnit, Comparator.nullsLast(String::compareTo));
            case "dutyType" -> Comparator.comparing(DutyStat::getDutyType,
                    Comparator.nullsLast(String::compareTo));
            case "person" -> Comparator.comparing(DutyStat::getPerson,
                    Comparator.nullsLast(String::compareTo));
            case "timeText" -> Comparator.comparing(DutyStat::getTimeText,
                    Comparator.nullsLast(String::compareTo));
            case "note" -> Comparator.comparing(DutyStat::getNote, Comparator.nullsLast(String::compareTo));
            case "ownerName" -> Comparator.comparing(DutyStat::getOwnerName,
                    Comparator.nullsLast(String::compareTo));
            case "createdAt" -> Comparator.comparing(DutyStat::getCreatedAt,
                    Comparator.nullsLast(Comparator.naturalOrder()));
            case "updatedAt" -> Comparator.comparing(DutyStat::getUpdatedAt,
                    Comparator.nullsLast(Comparator.naturalOrder()));
            default -> Comparator.comparing(DutyStat::getId, Comparator.nullsLast(Comparator.naturalOrder()));
        };
        cmp = cmp.thenComparing(DutyStat::getId, Comparator.nullsLast(Comparator.naturalOrder()));
        return asc ? cmp : cmp.reversed();
    }

    // ==================== 增 / 改 / 删 ====================

    @Transactional
    public Map<String, Object> create(Map<String, Object> body, AuthContext.CurrentUser u) {
        DutyStat s = new DutyStat();
        s.setOwnerUserId(u.userId());
        s.setOwnerName(displayNameOf(u.userId()));
        // §27.3：录入单位 = 创建者组织名快照，写入后不可编辑
        s.setEntryUnit(clip(orgNameOf(u.orgId()), ENTRY_UNIT_MAX));
        apply(s, body, u, true);
        LocalDateTime now = LocalDateTime.now();
        s.setCreatedAt(now);
        s.setUpdatedAt(now);
        statRepo.save(s);
        log.info("账号 {} 新增公共勤务 #{}（{} / {}）", u.username(), s.getId(), s.getUnit(), s.getDutyType());
        return view(s);
    }

    /** 改：仅录入人本人，越权 403。 */
    @Transactional
    public Map<String, Object> update(Long id, Map<String, Object> body, AuthContext.CurrentUser u) {
        DutyStat s = mustGet(id);
        assertOwner(s, u);
        apply(s, body, u, false);
        s.setUpdatedAt(LocalDateTime.now());
        statRepo.save(s);
        log.info("账号 {} 修改公共勤务 #{}", u.username(), id);
        return view(s);
    }

    /** 删：仅录入人本人，越权 403。 */
    @Transactional
    public Map<String, Object> delete(Long id, AuthContext.CurrentUser u) {
        DutyStat s = mustGet(id);
        assertOwner(s, u);
        statRepo.delete(s);
        log.info("账号 {} 删除公共勤务 #{}", u.username(), id);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", id);
        data.put("deleted", true);
        return data;
    }

    // ==================== 内部 ====================

    private DutyStat mustGet(Long id) {
        return statRepo.findById(id)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "公共勤务记录不存在：" + id));
    }

    private void assertOwner(DutyStat s, AuthContext.CurrentUser u) {
        if (!Objects.equals(s.getOwnerUserId(), u.userId())) {
            throw new BizException(BizException.FORBIDDEN, "只能修改或删除自己录入的公共勤务");
        }
    }

    /** 字段读取与校验：新建时单位缺省取本人单位；单位/类型必须是选择项之一。 */
    private void apply(DutyStat s, Map<String, Object> body, AuthContext.CurrentUser u, boolean creating) {
        String unit = Json.str(body, "unit", "unitName");
        if (unit == null || unit.isBlank()) {
            if (creating) {
                s.setUnit(orgNameOf(u.orgId()));
            }
        } else {
            String trimmed = unit.trim();
            if (!UNITS.contains(trimmed)) {
                throw new BizException(BizException.BAD_REQUEST,
                        "单位只能是 一部 / 二部 / 技术组 / 中心，实际为：" + unit);
            }
            s.setUnit(trimmed);
        }
        String dutyType = Json.str(body, "dutyType", "duty_type");
        if (dutyType != null && !dutyType.isBlank()) {
            String trimmed = dutyType.trim();
            if (!DUTY_TYPES.contains(trimmed)) {
                throw new BizException(BizException.BAD_REQUEST,
                        "类型只能是 纪律监督员 / 文体教员 / 大型勤务 / 小型勤务，实际为：" + dutyType);
            }
            s.setDutyType(trimmed);
        }
        if (creating || body.containsKey("person")) {
            s.setPerson(clip(Json.str(body, "person"), PERSON_MAX));
        }
        if (creating || body.containsKey("timeText") || body.containsKey("time_text")) {
            s.setTimeText(clip(Json.str(body, "timeText", "time_text", "time"), TIME_MAX));
        }
        if (creating || body.containsKey("note")) {
            s.setNote(clip(Json.str(body, "note"), NOTE_MAX));
        }
    }

    private Map<String, Object> view(DutyStat s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId());
        m.put("ownerUserId", s.getOwnerUserId());
        m.put("ownerName", s.getOwnerName());
        m.put("unit", s.getUnit());
        m.put("dutyType", s.getDutyType());
        m.put("person", s.getPerson());
        m.put("timeText", s.getTimeText());
        m.put("note", s.getNote());
        // §27.3：录入单位/录入时间，自动填充、不可编辑
        m.put("entryUnit", s.getEntryUnit());
        m.put("entryTime", s.getCreatedAt() == null ? null : ENTRY_TIME_FMT.format(s.getCreatedAt()));
        m.put("createdAt", DateParser.format(s.getCreatedAt()));
        m.put("updatedAt", DateParser.format(s.getUpdatedAt()));
        return m;
    }

    private String displayNameOf(Long userId) {
        return userRepo.findById(userId)
                .map(su -> su.getDisplayName() == null || su.getDisplayName().isBlank()
                        ? su.getUsername() : su.getDisplayName())
                .orElse(null);
    }

    private String orgNameOf(Long orgId) {
        return orgId == null ? null : orgRepo.findById(orgId).map(Org::getName).orElse(null);
    }

    private static String clip(String raw, int max) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String nullToBlank(String s) {
        return s == null ? "" : s;
    }

    /** 供控制器复用：单位/类型选择项。 */
    public static List<String> unitOptions() {
        return List.of("一部", "二部", "技术组", "中心");
    }

    public static List<String> dutyTypeOptions() {
        return List.of("纪律监督员", "文体教员", "大型勤务", "小型勤务");
    }
}
