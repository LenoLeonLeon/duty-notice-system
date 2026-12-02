package com.example.duty.service;

import com.example.duty.common.AuthContext;
import com.example.duty.common.BizException;
import com.example.duty.common.Json;
import com.example.duty.common.PersonTypes;
import com.example.duty.common.ScopeService;
import com.example.duty.common.SheetReader;
import com.example.duty.entity.Org;
import com.example.duty.entity.Person;
import com.example.duty.entity.PersonStatus;
import com.example.duty.entity.SysUser;
import com.example.duty.repo.OrgRepository;
import com.example.duty.repo.PersonRepository;
import com.example.duty.repo.PersonStatusRepository;
import com.example.duty.repo.SysUserRepository;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFFont;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 人员在位状态——增补 v2 §37.3 骨架，字段/筛选/导入按 **§38 改造**。
 *
 * <p>权限（§37.1 / §37.3-1，`§38 不变`）：**填写的只能是记录所属单位的 DEPT 账号**（一部/二部/技术组），
 * HQ / ADMIN / GUEST 只读（403）。读范围由 {@link ScopeService} 推导。
 *
 * <p>排序：{@code fill_time desc}（§38.4）。
 *
 * <p>整行配色（§38.4，后端为准）：离队时间或归队时间 {@code = 昨天 → YELLOW}、
 * {@code = 明天 → RED}、其它 {@code null}。
 */
@Service
public class PersonStatusService {

    private static final Logger log = LoggerFactory.getLogger(PersonStatusService.class);

    /** 五种类型，顺序即前端下拉顺序（§38.2） */
    public static final List<String> TYPES = List.of(
            PersonStatus.TRIP, PersonStatus.SECONDMENT,
            PersonStatus.LEAVE, PersonStatus.TRAINING, PersonStatus.HOSPITAL);

    /** type_code → category（§38.2 表：出差/借调=在位，探亲休假/学习培训/住院=不在位） */
    private static final Map<String, String> TYPE_CATEGORY = Map.of(
            PersonStatus.TRIP, PersonStatus.IN_PLACE,
            PersonStatus.SECONDMENT, PersonStatus.IN_PLACE,
            PersonStatus.LEAVE, PersonStatus.ABSENT,
            PersonStatus.TRAINING, PersonStatus.ABSENT,
            PersonStatus.HOSPITAL, PersonStatus.ABSENT);

    /** type_code → 中文 */
    private static final Map<String, String> TYPE_TEXT = new LinkedHashMap<>();

    /** 中文 / 别名 / code → type_code（导入与接口都按这张表认，大小写不敏感） */
    private static final Map<String, String> TEXT_TYPE = new HashMap<>();

    static {
        TYPE_TEXT.put(PersonStatus.TRIP, "出差");
        TYPE_TEXT.put(PersonStatus.SECONDMENT, "借调");
        TYPE_TEXT.put(PersonStatus.LEAVE, "探亲休假");
        TYPE_TEXT.put(PersonStatus.TRAINING, "学习培训");
        TYPE_TEXT.put(PersonStatus.HOSPITAL, "住院");
        for (Map.Entry<String, String> e : TYPE_TEXT.entrySet()) {
            TEXT_TYPE.put(e.getKey(), e.getKey());
            TEXT_TYPE.put(e.getValue(), e.getKey());
        }
        // 中文别名（导入表里常见的简写）
        TEXT_TYPE.put("请假", PersonStatus.LEAVE);
        TEXT_TYPE.put("休假", PersonStatus.LEAVE);
        TEXT_TYPE.put("探亲", PersonStatus.LEAVE);
        TEXT_TYPE.put("学习", PersonStatus.TRAINING);
        TEXT_TYPE.put("培训", PersonStatus.TRAINING);
        TEXT_TYPE.put("出差在外", PersonStatus.TRIP);
        TEXT_TYPE.put("帮工", PersonStatus.SECONDMENT);
    }

    /** 分类中文（§38.2：在位 / 不在位） */
    private static final Map<String, String> CATEGORY_TEXT = Map.of(
            PersonStatus.IN_PLACE, "在位",
            PersonStatus.ABSENT, "不在位");

    /** 审核状态中文（§41.3：待审核 / 已通过 / 已退回） */
    private static final Map<String, String> REVIEW_TEXT = new LinkedHashMap<>();

    static {
        REVIEW_TEXT.put(PersonStatus.PENDING, "待审核");
        REVIEW_TEXT.put(PersonStatus.APPROVED, "已通过");
        REVIEW_TEXT.put(PersonStatus.REJECTED, "已退回");
    }

    /** 整行配色标记 */
    public static final String YELLOW = "YELLOW";
    public static final String RED = "RED";

    /** §50.1：在位状态的三个相位 —— 现在有变动（默认）/ 未到时间 / 全部。 */
    public static final String PHASE_ACTIVE = "active";
    public static final String PHASE_UPCOMING = "upcoming";
    public static final String PHASE_ALL = "all";

    private static final int MAX_LOCATION = 128;
    private static final int MAX_REASON = 255;
    private static final int MAX_PHONE = 32;
    private static final int MAX_MANAGER = 64;
    private static final int MAX_REMARK = 500;
    /** 退回原因上限，与 {@code person_status.review_note varchar(255)} 对齐 */
    private static final int MAX_REVIEW_NOTE = 255;

    private static final DateTimeFormatter OUT_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter OUT_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** 时间列可接受的输入格式（"yyyy-MM-dd" 补 00:00，§38.5 明确要求） */
    private static final List<DateTimeFormatter> TIME_FORMATS = List.of(
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
            DateTimeFormatter.ofPattern("yyyy-M-d H:mm"),
            DateTimeFormatter.ofPattern("yyyy/M/d HH:mm"),
            DateTimeFormatter.ofPattern("yyyy/M/d H:mm"),
            DateTimeFormatter.ofPattern("yyyy.M.d HH:mm"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"),
            DateTimeFormatter.ISO_LOCAL_DATE_TIME);

    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("yyyy-M-d"),
            DateTimeFormatter.ofPattern("yyyy/M/d"),
            DateTimeFormatter.ofPattern("yyyy.M.d"),
            DateTimeFormatter.ofPattern("yyyy年M月d日"));

    public record ExportFile(byte[] bytes, String fileName) {
    }

    /** 导入表头别名 → 内部键（表头按列名匹配，顺序可乱） */
    private static final Map<String, String> HEADER_KEYS = new HashMap<>();

    static {
        HEADER_KEYS.put("姓名", "name");
        HEADER_KEYS.put("名字", "name");
        HEADER_KEYS.put("在外类型", "type");
        HEADER_KEYS.put("类型", "type");
        HEADER_KEYS.put("在外地点", "location");
        HEADER_KEYS.put("地点", "location");
        HEADER_KEYS.put("具体原因", "reason");
        HEADER_KEYS.put("原因", "reason");
        HEADER_KEYS.put("离队时间", "leaveTime");
        HEADER_KEYS.put("归队时间", "returnTime");
        HEADER_KEYS.put("联系电话", "phone");
        HEADER_KEYS.put("电话", "phone");
        HEADER_KEYS.put("管理责任人", "manager");
        HEADER_KEYS.put("责任人", "manager");
        HEADER_KEYS.put("备注", "remark");
    }

    private final PersonStatusRepository repo;
    private final PersonRepository personRepo;
    private final OrgRepository orgRepo;
    private final SysUserRepository userRepo;
    private final ScopeService scopeService;
    private final LogService logService;

    public PersonStatusService(PersonStatusRepository repo, PersonRepository personRepo,
                               OrgRepository orgRepo, SysUserRepository userRepo,
                               ScopeService scopeService, LogService logService) {
        this.repo = repo;
        this.personRepo = personRepo;
        this.orgRepo = orgRepo;
        this.userRepo = userRepo;
        this.scopeService = scopeService;
        this.logService = logService;
    }

    // ==================== 读 ====================

    /**
     * 列表：分类 / 类型（多值逗号分隔）/ 单位 / 关键字（姓名·地点·责任人）/ 日期范围 / 审核状态，
     * 按 {@code fill_time desc} 排，最新的填报在最上（§38.3 / §38.4）。
     *
     * <p>§41.2 可见性：APPROVED 全员可见；PENDING/REJECTED 只有「该记录 org_id 所属单位的账号 +
     * 中心 + 管理员」看得到——部门看别单位的未审核记录会被这一层直接滤掉。
     */
    @Transactional(readOnly = true)
    public Map<String, Object> list(Long orgId, String category, String typeCode,
                                    String from, String to, String keyword, String reviewStatus,
                                    String backed, String phase) {
        AuthContext.CurrentUser u = AuthContext.require();
        String cat = parseCategoryOrNull(category);
        List<String> types = parseTypeCodes(typeCode);
        LocalDate fromDate = parseDateOrNull(from, "from");
        LocalDate toDate = parseDateOrNull(to, "to");
        String review = parseReviewStatusOrNull(reviewStatus);
        String backedFilter = parseBackedOrNull(backed);
        String phaseFilter = parsePhaseOrNull(phase);
        LocalDate today = LocalDate.now();
        String kw = keyword == null ? null : keyword.trim().toLowerCase(Locale.ROOT);

        // §41.2 之后行可见性不再等同于「只看本单位」：本单位全部 + 别单位 APPROVED 都要出来，
        // 所以这里先取全量，再由 visibleTo 逐行判定；orgId 参数仍是一个确定的过滤条件。
        List<PersonStatus> rows = repo.findAllByOrderByFillTimeDescIdDesc();

        Map<Long, Person> persons = personMap();
        Map<Long, String> orgNames = orgNameMap();
        Map<Long, String> userNames = userNameMap();
        List<Map<String, Object>> items = new ArrayList<>();
        for (PersonStatus s : rows) {
            if (!visibleTo(u, s)) {
                continue;
            }
            if (orgId != null && !orgId.equals(s.getOrgId())) {
                continue;
            }
            if (review != null && !review.equals(reviewStatusOf(s))) {
                continue;
            }
            if (!backedMatches(s, backedFilter)) {
                continue;
            }
            // §50.1：权限（visibleTo，已在最前）过滤完再按相位收口，与其它筛选叠加
            if (!phaseMatches(s, phaseFilter, today)) {
                continue;
            }
            if (cat != null && !cat.equals(s.getCategory())) {
                continue;
            }
            if (!types.isEmpty() && (s.getTypeCode() == null || !types.contains(s.getTypeCode()))) {
                continue;
            }
            LocalDate anchor = anchorDate(s);
            if (fromDate != null && (anchor == null || anchor.isBefore(fromDate))) {
                continue;
            }
            if (toDate != null && (anchor == null || anchor.isAfter(toDate))) {
                continue;
            }
            Person p = persons.get(s.getPersonId());
            String name = p == null ? "" : nvl(p.getName());
            if (kw != null && !kw.isEmpty()) {
                String pos = p == null ? "" : nvl(p.getPosition()).toLowerCase(Locale.ROOT);
                if (!name.toLowerCase(Locale.ROOT).contains(kw)
                        && !pos.contains(kw)
                        && !nvl(s.getLocation()).toLowerCase(Locale.ROOT).contains(kw)
                        && !nvl(s.getManager()).toLowerCase(Locale.ROOT).contains(kw)
                        && !nvl(s.getReason()).toLowerCase(Locale.ROOT).contains(kw)) {
                    continue;
                }
            }
            items.add(view(s, p, orgNames, userNames));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", items.size());
        out.put("types", typeOptions());
        out.put("categories", List.of(
                categoryOption(PersonStatus.IN_PLACE), categoryOption(PersonStatus.ABSENT)));
        out.put("today", LocalDate.now().format(OUT_DATE));
        return out;
    }

    /**
     * 在位率统计（增补 v2 §43.2）。
     *
     * <p>口径：
     * <ul>
     *   <li>人员范围 = 当前账号可见的名册（复用 {@link #resolveReadOrg}：中心/管理员全部，
     *       DEPT 本单位，访客按 {@link ScopeService} 推导）</li>
     *   <li>不在位 = 该人存在一条**当前账号可见**（{@link #visibleTo}，§41.2）、类型
     *       {@code ABSENT} 的记录，且「离队时间 &lt;= date」且「归队时间为空 或 &gt; date」</li>
     *   <li>在位 = 其余所有人；管理人员/基层员工按 {@code person_type} 分组，未分类只进总计</li>
     *   <li>rate = inPlace / total × 100，保留一位小数（HALF_UP）；total=0 时 0.0</li>
     * </ul>
     */
    @Transactional(readOnly = true)
    public Map<String, Object> rate(Long orgId, String date) {
        AuthContext.CurrentUser u = AuthContext.require();
        LocalDate day = date == null || date.isBlank() ? LocalDate.now() : parseDateOrNull(date, "date");
        Long scope = resolveReadOrg(u, orgId);

        List<Person> persons = new ArrayList<>();
        for (Person p : personRepo.findByDeletedOrderBySortNoAscIdAsc(Boolean.FALSE)) {
            if (scope != null && !scope.equals(p.getOrgId())) {
                continue;
            }
            persons.add(p);
        }

        // 当天不在位的人员 id：只看当前账号可见的状态记录（中心含待审核，部门只看本单位）
        // §44.4：已归队确认（backed=1）的人一律算在位 → 这类记录不参与「不在位」判定
        java.util.Set<Long> absentIds = new java.util.HashSet<>();
        for (PersonStatus s : repo.findAllByOrderByFillTimeDescIdDesc()) {
            if (!visibleTo(u, s) || s.isBacked() || !PersonStatus.ABSENT.equals(categoryOf(s))) {
                continue;
            }
            if (absentOn(s, day)) {
                absentIds.add(s.getPersonId());
            }
        }

        int totalTotal = 0;
        int totalIn = 0;
        int officerTotal = 0;
        int officerIn = 0;
        int soldierTotal = 0;
        int soldierIn = 0;
        for (Person p : persons) {
            boolean inPlace = !absentIds.contains(p.getId());
            totalTotal++;
            if (inPlace) {
                totalIn++;
            }
            String type = p.getPersonType();
            if (PersonTypes.MANAGER.equals(type)) {
                officerTotal++;
                if (inPlace) {
                    officerIn++;
                }
            } else if (PersonTypes.STAFF.equals(type)) {
                soldierTotal++;
                if (inPlace) {
                    soldierIn++;
                }
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("date", day.format(OUT_DATE));
        out.put("total", group(totalTotal, totalIn));
        out.put("officer", group(officerTotal, officerIn));
        out.put("soldier", group(soldierTotal, soldierIn));
        return out;
    }

    /** §43.2 的「不在位」判定：离队时间必须已到（<= 当天），且尚未归队（归队为空或 > 当天）。 */
    private static boolean absentOn(PersonStatus s, LocalDate day) {
        LocalDateTime leave = s.getLeaveTime();
        if (leave == null) {
            // 离队时间缺失时「离队 <= 当天」无从成立，按在位处理（不猜）
            return false;
        }
        if (leave.toLocalDate().isAfter(day)) {
            return false;
        }
        LocalDateTime back = s.getReturnTime();
        return back == null || back.toLocalDate().isAfter(day);
    }

    /** 记录的 ABSENT 判断：优先 category，为空时按 type_code 兜底（升级前的存量行）。 */
    private static String categoryOf(PersonStatus s) {
        String cat = s.getCategory();
        return cat != null ? cat : TYPE_CATEGORY.get(s.getTypeCode());
    }

    /** 一组统计：{total, inPlace, rate}，rate 一位小数 HALF_UP，total=0 时为 0.0。 */
    private static Map<String, Object> group(int total, int inPlace) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", total);
        m.put("inPlace", inPlace);
        m.put("rate", rateOf(inPlace, total));
        return m;
    }

    private static double rateOf(int inPlace, int total) {
        if (total <= 0) {
            return 0.0;
        }
        return BigDecimal.valueOf(inPlace)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(total), 1, RoundingMode.HALF_UP)
                .doubleValue();
    }

    // ==================== 写 ====================

    /** 新增一条在位状态（仅记录所属单位的 DEPT 账号；人必须在本单位名册里）。 */
    @Transactional
    public Map<String, Object> create(Map<String, Object> body) {
        AuthContext.CurrentUser u = requireUnitWriter();
        Long personId = Json.lng(body, "personId", "person_id");
        if (personId == null) {
            throw new BizException(BizException.BAD_REQUEST, "请选择人员（personId）");
        }
        Person p = requirePersonOfOwnOrg(u, personId);
        // §38 补充：同一个人只保留一条在位状态——已有则更新那一条，避免「一人多条」让按姓名导入产生歧义
        PersonStatus s = repo.findFirstByPersonIdAndOrgIdOrderByFillTimeDescIdDesc(personId, p.getOrgId())
                .orElseGet(PersonStatus::new);
        boolean isNew = s.getId() == null;
        s.setPersonId(personId);
        s.setOrgId(p.getOrgId());
        s.setFilledBy(u.userId());
        apply(s, body, true);
        applyReviewOnWrite(s, u);
        LocalDateTime now = LocalDateTime.now();
        if (s.getFillTime() == null) {
            s.setFillTime(now);
        }
        if (isNew) {
            s.setCreatedAt(now);
        }
        s.setUpdatedAt(now);
        repo.save(s);
        logService.write(u.userId(), u.username(), "PERSON_STATUS_CREATE", "person_status",
                "填报 " + nvl(p.getName()) + " 为 " + typeText(s.getTypeCode()));
        log.info("填报人员在位状态 #{}：{} → {}（orgId={}）", s.getId(), p.getName(),
                s.getTypeCode(), s.getOrgId());
        return view(s, p, orgNameMap(), userNameMap());
    }

    /** 修改（仅记录所属单位的 DEPT 账号；别单位记录 403）。 */
    @Transactional
    public Map<String, Object> update(Long id, Map<String, Object> body) {
        AuthContext.CurrentUser u = requireUnitWriter();
        PersonStatus s = repo.findById(id)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "记录不存在：" + id));
        assertOwnOrg(u, s);
        Long personId = Json.lng(body, "personId", "person_id");
        if (personId != null && !personId.equals(s.getPersonId())) {
            Person np = requirePersonOfOwnOrg(u, personId);
            s.setPersonId(personId);
            s.setOrgId(np.getOrgId());
        }
        apply(s, body, false);
        applyReviewOnWrite(s, u);
        if (s.getFillTime() == null) {
            s.setFillTime(LocalDateTime.now());
        }
        s.setUpdatedAt(LocalDateTime.now());
        repo.save(s);
        Person p = personRepo.findById(s.getPersonId()).orElse(null);
        logService.write(u.userId(), u.username(), "PERSON_STATUS_UPDATE", "person_status",
                "修改状态 #" + id + " → " + typeText(s.getTypeCode()));
        return view(s, p, orgNameMap(), userNameMap());
    }

    /** 删除（仅记录所属单位的 DEPT 账号；别单位记录 403）。 */
    @Transactional
    public void delete(Long id) {
        AuthContext.CurrentUser u = requireUnitWriter();
        PersonStatus s = repo.findById(id)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "记录不存在：" + id));
        assertOwnOrg(u, s);
        repo.delete(s);
        logService.write(u.userId(), u.username(), "PERSON_STATUS_DELETE", "person_status",
                "删除状态记录 #" + id);
    }

    // ==================== 导出 ====================

    /**
     * 导出 .xlsx：表头**固定**为 §38.5 的 10 列，§41.3 在末尾追加「审核状态」「退回原因」两列
     * （导入时按列名匹配，这两列不在 {@link #HEADER_KEYS} 里 → 自动忽略，保证导出→改→再导入闭环），
     * 时间列 yyyy-MM-dd HH:mm，昨天/明天两行按 §38.4 整行着色。
     */
    @Transactional(readOnly = true)
    public ExportFile export(Long orgId, String category, String typeCode,
                             String from, String to, String keyword, String reviewStatus,
                             String backed, String phase) {
        AuthContext.CurrentUser u = AuthContext.require();
        Map<String, Object> data = list(orgId, category, typeCode, from, to, keyword, reviewStatus, backed, phase);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) data.get("items");
        String orgName = "全部";
        Long scope = resolveReadOrg(u, orgId);
        if (scope != null) {
            orgName = orgNameMap().getOrDefault(scope, "未知单位");
        }
        String fileName = "人员在位状态-" + orgName + "-"
                + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd")) + ".xlsx";

        String[] heads = {"姓名", "部职别", "在外类型", "在外地点", "具体原因",
                "离队时间", "归队时间", "联系电话", "管理责任人", "备注",
                "审核状态", "退回原因", "归队状态"};
        try (XSSFWorkbook wb = new XSSFWorkbook();
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("人员在位状态");
            Styles st = new Styles(wb);
            Row head = sheet.createRow(0);
            for (int i = 0; i < heads.length; i++) {
                Cell c = head.createCell(i);
                c.setCellValue(heads[i]);
                c.setCellStyle(st.head);
            }
            int[] widths = {3200, 5200, 3600, 5200, 6400, 4200, 4200, 3600, 3600, 8000, 3600, 6400, 3600};
            for (int i = 0; i < widths.length; i++) {
                sheet.setColumnWidth(i, widths[i]);
            }

            int rowIdx = 1;
            for (Map<String, Object> m : items) {
                CellStyle style = styleOf(st, objStr(m.get("rowColor")));
                Row row = sheet.createRow(rowIdx++);
                row.setHeight((short) 400);
                String[] vals = {objStr(m.get("personName")), objStr(m.get("position")),
                        objStr(m.get("typeText")), objStr(m.get("location")),
                        objStr(m.get("reason")), objStr(m.get("leaveTime")),
                        objStr(m.get("returnTime")), objStr(m.get("phone")),
                        objStr(m.get("manager")), objStr(m.get("remark")),
                        objStr(m.get("reviewStatusText")), objStr(m.get("reviewNote")),
                        objStr(m.get("backedStatusText"))};
                for (int i = 0; i < vals.length; i++) {
                    Cell c = row.createCell(i);
                    c.setCellValue(vals[i]);
                    c.setCellStyle(style);
                }
            }
            sheet.createFreezePane(0, 1);
            wb.write(bos);
            return new ExportFile(bos.toByteArray(), fileName);
        } catch (IOException e) {
            throw new BizException(BizException.SERVER_ERROR, "导出失败：" + e.getMessage());
        }
    }

    // ==================== 按姓名导入 ====================

    /**
     * 导入（xlsx / xls / csv）：**匹配键 = 姓名**，限定在本单位名册内（§38.5）。
     * <ul>
     *   <li>表头按列名匹配，顺序可乱；「在外类型」接受中文（出差/借调/探亲休假/学习培训/住院）或 code</li>
     *   <li>姓名在名册里找不到 → 该行进 {@code errors}；重名 → 该行进 {@code errors}</li>
     *   <li>该人员已有在位状态记录 → update；没有 → insert</li>
     *   <li>空白单元格不覆盖既有值（导出里为空的列不会把已有数据抹掉）</li>
     *   <li>已有记录的 {@code fill_time} 不被改写，未改动的行一字不动（只统计为 skipped）</li>
     * </ul>
     */
    @Transactional
    public Map<String, Object> importFile(MultipartFile file, Long orgId) {
        AuthContext.CurrentUser u = requireUnitWriter();
        if (file == null || file.isEmpty()) {
            throw new BizException(BizException.BAD_REQUEST, "请选择要导入的 xlsx 或 csv 文件");
        }
        if (orgId == null) {
            throw new BizException(BizException.BAD_REQUEST, "请指定单位（orgId）");
        }
        // §40：部门/技术组只能导入本单位；中心/管理员可导入任意单位（单位由参数指定）
        if (u.isUnit() && (u.orgId() == null || !orgId.equals(u.orgId()))) {
            throw new BizException(BizException.FORBIDDEN, "本单位只能导入本单位的在位状态");
        }
        Org org = orgRepo.findById(orgId)
                .orElseThrow(() -> new BizException(BizException.BAD_REQUEST, "单位不存在：" + orgId));

        // 本单位名册：姓名 → 人员列表（多于一个即重名，该行报错）
        Map<String, List<Person>> roster = new HashMap<>();
        for (Person p : personRepo.findByDeletedOrderBySortNoAscIdAsc(Boolean.FALSE)) {
            if (!orgId.equals(p.getOrgId())) {
                continue;
            }
            String name = p.getName() == null ? "" : p.getName().trim();
            if (name.isEmpty()) {
                continue;
            }
            roster.computeIfAbsent(name, k -> new ArrayList<>()).add(p);
        }

        SheetReader.SheetData data;
        try {
            data = SheetReader.read(file);
        } catch (IOException e) {
            throw new BizException(BizException.BAD_REQUEST, "文件读取失败：" + e.getMessage());
        }

        int inserted = 0;
        int updated = 0;
        int skipped = 0;
        List<Map<String, Object>> errors = new ArrayList<>();
        Map<String, PersonStatus> touched = new HashMap<>();

        for (SheetReader.Line row : data.rows()) {
            int rowNo = row.rowNo();
            List<String> cells = row.cells();
            if (cells.stream().allMatch(v -> v == null || v.isBlank())) {
                continue;
            }
            Map<String, String> byKey = new LinkedHashMap<>();
            for (int i = 0; i < cells.size() && i < data.headers().size(); i++) {
                String head = data.headers().get(i);
                String key = head == null ? null : HEADER_KEYS.get(head.trim());
                if (key != null) {
                    byKey.put(key, cells.get(i));
                }
            }
            String name = byKey.get("name") == null ? "" : byKey.get("name").trim();
            if (name.isEmpty()) {
                addError(errors, rowNo, "姓名为空，无法按姓名匹配名册");
                continue;
            }
            List<Person> hits = roster.get(name);
            if (hits == null || hits.isEmpty()) {
                addError(errors, rowNo, "本单位名册中找不到「" + name + "」");
                continue;
            }
            if (hits.size() > 1) {
                addError(errors, rowNo, "本单位名册中有 " + hits.size() + " 个同名「" + name
                        + "」，无法确定是哪一位");
                continue;
            }
            Person person = hits.get(0);
            String typeCell = byKey.get("type");
            String typeCode;
            try {
                typeCode = requireType(typeCell);
            } catch (BizException e) {
                addError(errors, rowNo, e.getMessage());
                continue;
            }
            PersonStatus s = touched.get(name);
            if (s == null) {
                s = repo.findFirstByPersonIdAndOrgIdOrderByFillTimeDescIdDesc(person.getId(), orgId)
                        .orElse(null);
            }
            boolean isNew = s == null;
            if (isNew) {
                s = new PersonStatus();
                s.setPersonId(person.getId());
                s.setOrgId(orgId);
                s.setFilledBy(u.userId());
                // §41.1：导入也是一次提交，部门/技术组来的行进 PENDING，中心/管理员来的直接 APPROVED
                applyReviewOnWrite(s, u);
            }
            String before = fingerprint(s);
            s.setTypeCode(typeCode);
            s.setCategory(TYPE_CATEGORY.get(typeCode));
            if (notBlank(byKey.get("location"))) {
                s.setLocation(clip(byKey.get("location"), MAX_LOCATION));
            }
            if (notBlank(byKey.get("reason"))) {
                s.setReason(clip(byKey.get("reason"), MAX_REASON));
            }
            if (notBlank(byKey.get("phone"))) {
                s.setPhone(clip(byKey.get("phone"), MAX_PHONE));
            }
            if (notBlank(byKey.get("manager"))) {
                s.setManager(clip(byKey.get("manager"), MAX_MANAGER));
            }
            if (notBlank(byKey.get("remark"))) {
                s.setRemark(clip(byKey.get("remark"), MAX_REMARK));
            }
            try {
                if (notBlank(byKey.get("leaveTime"))) {
                    s.setLeaveTime(parseTime(byKey.get("leaveTime"), "离队时间"));
                }
                if (notBlank(byKey.get("returnTime"))) {
                    s.setReturnTime(parseTime(byKey.get("returnTime"), "归队时间"));
                }
            } catch (BizException e) {
                addError(errors, rowNo, e.getMessage());
                continue;
            }
            LocalDateTime now = LocalDateTime.now();
            if (isNew) {
                s.setFillTime(now);
                s.setCreatedAt(now);
                s.setUpdatedAt(now);
                repo.save(s);
                touched.put(name, s);
                inserted++;
                continue;
            }
            if (before.equals(fingerprint(s))) {
                // 一字未变：不写库、不动 updated_at / fill_time
                touched.put(name, s);
                skipped++;
                continue;
            }
            s.setUpdatedAt(now);
            applyReviewOnWrite(s, u);
            repo.save(s);
            touched.put(name, s);
            updated++;
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("inserted", inserted);
        out.put("updated", updated);
        out.put("skipped", skipped);
        out.put("errors", errors);
        logService.write(u.userId(), u.username(), "PERSON_STATUS_IMPORT", "person_status",
                "导入 " + org.getName() + " 在位状态：新增 " + inserted + "、更新 " + updated
                        + "、未变 " + skipped + "、错误 " + errors.size());
        log.info("在位状态导入完成（orgId={}）：inserted={} updated={} skipped={} errors={}",
                orgId, inserted, updated, skipped, errors.size());
        return out;
    }

    // ==================== 审核（§41.1，仅中心/管理员） ====================

    /** POST /api/person-status/{id}/approve → APPROVED。 */
    @Transactional
    public Map<String, Object> approve(Long id) {
        AuthContext.CurrentUser u = AuthContext.requireCamp();
        PersonStatus s = repo.findById(id)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "记录不存在：" + id));
        requirePending(s);
        s.setReviewStatus(PersonStatus.APPROVED);
        s.setReviewedBy(u.userId());
        s.setReviewedAt(LocalDateTime.now());
        s.setReviewNote(null);
        s.setUpdatedAt(LocalDateTime.now());
        repo.save(s);
        Person p = personRepo.findById(s.getPersonId()).orElse(null);
        logService.write(u.userId(), u.username(), "PERSON_STATUS_APPROVE", "person_status",
                "审核通过在位状态 #" + id + "（" + (p == null ? "" : nvl(p.getName())) + "）");
        log.info("在位状态 #{} 审核通过（审核人={}）", id, u.username());
        return view(s, p, orgNameMap(), userNameMap());
    }

    /** POST /api/person-status/{id}/reject body {note} → REJECTED + 退回原因（note 必填非空）。 */
    @Transactional
    public Map<String, Object> reject(Long id, Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.requireCamp();
        String note = Json.str(body, "note", "reason", "reviewNote", "review_note");
        String text = note == null ? "" : note.trim();
        if (text.isEmpty()) {
            throw new BizException(BizException.BAD_REQUEST, "退回原因（note）不能为空");
        }
        PersonStatus s = repo.findById(id)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "记录不存在：" + id));
        requirePending(s);
        s.setReviewStatus(PersonStatus.REJECTED);
        s.setReviewedBy(u.userId());
        s.setReviewedAt(LocalDateTime.now());
        s.setReviewNote(clip(text, MAX_REVIEW_NOTE));
        s.setUpdatedAt(LocalDateTime.now());
        repo.save(s);
        Person p = personRepo.findById(s.getPersonId()).orElse(null);
        logService.write(u.userId(), u.username(), "PERSON_STATUS_REJECT", "person_status",
                "退回在位状态 #" + id + "：" + text);
        log.info("在位状态 #{} 已退回（审核人={}）：{}", id, u.username(), text);
        return view(s, p, orgNameMap(), userNameMap());
    }

    /** §41.1：只有 PENDING 的记录可以审核，其余一律 409。 */
    private void requirePending(PersonStatus s) {
        if (!PersonStatus.PENDING.equals(reviewStatusOf(s))) {
            throw new BizException(BizException.CONFLICT, "只有待审核的记录可以审核");
        }
    }

    // ==================== 归队确认（§44.3） ====================

    /**
     * POST /api/person-status/{id}/back → 归队确认：{@code backed=1}、{@code backed_at=now}、
     * {@code backed_by=当前账号}。
     *
     * <p>权限：**该记录所属单位的 DEPT 账号 + 中心/管理员**（与填报权限一致）；其它 403。
     * 已归队的记录再次确认为 409「该记录已归队确认」。记录不删除，只靠 backed 离开默认列表。
     */
    @Transactional
    public Map<String, Object> back(Long id) {
        AuthContext.CurrentUser u = AuthContext.require();
        if (u.isVisitor()) {
            throw new BizException(BizException.FORBIDDEN, AuthContext.GUEST_READONLY);
        }
        PersonStatus s = repo.findById(id)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "记录不存在：" + id));
        boolean ownUnit = u.isUnit() && u.orgId() != null && u.orgId().equals(s.getOrgId());
        if (!ownUnit && !u.isHq()) {
            throw new BizException(BizException.FORBIDDEN, "只能确认本单位的归队记录");
        }
        if (s.isBacked()) {
            throw new BizException(BizException.CONFLICT, "该记录已归队确认");
        }
        LocalDateTime now = LocalDateTime.now();
        s.setBacked(Boolean.TRUE);
        s.setBackedAt(now);
        s.setBackedBy(u.userId());
        s.setUpdatedAt(now);
        repo.save(s);
        Person p = personRepo.findById(s.getPersonId()).orElse(null);
        logService.write(u.userId(), u.username(), "PERSON_STATUS_BACK", "person_status",
                "归队确认 #" + id + "（" + nvl(p == null ? null : p.getName()) + "）");
        log.info("在位状态 #{} 归队确认（确认人={}）", id, u.username());
        return view(s, p, orgNameMap(), userNameMap());
    }

    // ==================== 撤销归队（§45.1） ====================

    /**
     * POST /api/person-status/{id}/unback → 撤销归队确认：{@code backed=0}、{@code backed_at=null}、
     * {@code backed_by=null}。
     *
     * <p>权限与 {@link #back} 一致：该记录所属单位的 DEPT 账号 + 中心/管理员。未归队的记录 409。
     * 撤销后该记录重新回到「在位状态」默认列表，人员信息的「当前状态」恢复显示。
     */
    @Transactional
    public Map<String, Object> unback(Long id) {
        AuthContext.CurrentUser u = AuthContext.require();
        if (u.isVisitor()) {
            throw new BizException(BizException.FORBIDDEN, AuthContext.GUEST_READONLY);
        }
        PersonStatus s = repo.findById(id)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "记录不存在：" + id));
        boolean ownUnit = u.isUnit() && u.orgId() != null && u.orgId().equals(s.getOrgId());
        if (!ownUnit && !u.isHq()) {
            throw new BizException(BizException.FORBIDDEN, "只能撤销本单位的归队确认");
        }
        if (!s.isBacked()) {
            throw new BizException(BizException.CONFLICT, "该记录尚未归队确认");
        }
        s.setBacked(Boolean.FALSE);
        s.setBackedAt(null);
        s.setBackedBy(null);
        s.setUpdatedAt(LocalDateTime.now());
        repo.save(s);
        Person p = personRepo.findById(s.getPersonId()).orElse(null);
        logService.write(u.userId(), u.username(), "PERSON_STATUS_UNBACK", "person_status",
                "撤销归队确认 #" + id + "（" + nvl(p == null ? null : p.getName()) + "）");
        log.info("在位状态 #{} 撤销归队确认（操作人={}）", id, u.username());
        return view(s, p, orgNameMap(), userNameMap());
    }

    // ==================== 最近归队记录（§45.2） ====================

    /** 「最近归队」默认窗口：30 天（§45.2）。 */
    public static final int DEFAULT_BACKED_DAYS = 30;

    /**
     * GET /api/person-status/backed?days=30&amp;orgId= → {@code backed=1} 且
     * {@code backed_at >= 今天-days} 的记录，按 {@code backed_at desc}。
     *
     * <p>超过窗口的记录**不删除**，只是不再出现在这里（历史仍在 {@link #yearly} 里）。
     */
    @Transactional(readOnly = true)
    public Map<String, Object> recentBacked(Integer days, Long orgId) {
        AuthContext.CurrentUser u = AuthContext.require();
        int d = (days == null || days <= 0) ? DEFAULT_BACKED_DAYS : Math.min(days, 3650);
        LocalDate cutoff = LocalDate.now().minusDays(d);
        Long scope = resolveReadOrg(u, orgId);

        Map<Long, Person> persons = personMap();
        Map<Long, String> orgNames = orgNameMap();
        Map<Long, String> userNames = userNameMap();

        List<PersonStatus> rows = new ArrayList<>();
        for (PersonStatus s : repo.findAllByOrderByFillTimeDescIdDesc()) {
            if (!s.isBacked() || s.getBackedAt() == null) {
                continue;
            }
            if (!visibleTo(u, s)) {
                continue;
            }
            if (scope != null && !scope.equals(s.getOrgId())) {
                continue;
            }
            if (s.getBackedAt().toLocalDate().isBefore(cutoff)) {
                continue;
            }
            rows.add(s);
        }
        rows.sort(Comparator.comparing(PersonStatus::getBackedAt).reversed());

        List<Map<String, Object>> items = new ArrayList<>();
        for (PersonStatus s : rows) {
            Person p = persons.get(s.getPersonId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", s.getId());
            m.put("personId", s.getPersonId());
            m.put("personName", p == null ? "" : nvl(p.getName()));
            m.put("position", p == null ? "" : nvl(p.getPosition()));
            m.put("typeCode", s.getTypeCode());
            m.put("typeText", typeText(s.getTypeCode()));
            m.put("location", s.getLocation());
            m.put("leaveTime", formatTime(s.getLeaveTime()));
            m.put("returnTime", formatTime(s.getReturnTime()));
            m.put("backedAt", formatTime(s.getBackedAt()));
            m.put("backedByName", s.getBackedBy() == null ? null : userNames.get(s.getBackedBy()));
            m.put("orgId", s.getOrgId());
            m.put("orgName", orgNames.getOrDefault(s.getOrgId(), ""));
            items.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", d);
        out.put("since", cutoff.format(OUT_DATE));
        out.put("total", items.size());
        out.put("items", items);
        return out;
    }

    // ==================== 全年状态统计（§45.3 / §45.4） ====================

    /** 「未分类」人员类别桶（{@code person_type} 为空时的归宿，只影响统计分组，不落库）。 */
    private static final String PERSON_TYPE_NONE = "NONE";

    /**
     * 一条记录在某一年度内的统计行（明细与聚合共用）。
     */
    private record YearRow(Long personId, String personName, String position, String personType,
                           String typeCode, String location, String reason,
                           LocalDateTime leaveTime, LocalDateTime returnTime,
                           int days, String reviewStatus, boolean backed, Long orgId) {
    }

    /**
     * GET /api/person-status/yearly?year=&amp;orgId= → 全年状态统计（§45.3）。
     *
     * <p>口径：
     * <ul>
     *   <li>取当前账号可见（{@link #visibleTo}，§46）且组织范围匹配的记录；审核状态、{@code backed} 都不限</li>
     *   <li>只统计与当年**有交集**的记录：交集天数 =
     *       {@code min(归队时间 or 今天, 当年12-31) - max(离队时间, 当年1-1) + 1}（按日期），&lt;= 0 不计</li>
     *   <li>跨年按交集分别计入各年（12-28 离队、次年 01-05 归队 → 当年 4 天、次年 5 天）</li>
     * </ul>
     */
    @Transactional(readOnly = true)
    public Map<String, Object> yearly(Integer year, Long orgId) {
        AuthContext.CurrentUser u = AuthContext.require();
        int y = year == null ? LocalDate.now().getYear() : year;
        if (y < 1970 || y > 9999) {
            throw new BizException(BizException.BAD_REQUEST, "year 非法：" + y);
        }
        LocalDate yStart = LocalDate.of(y, 1, 1);
        LocalDate yEnd = LocalDate.of(y, 12, 31);
        Long scope = resolveReadOrg(u, orgId);

        Map<Long, Person> persons = personMap();
        Map<Long, String> orgNames = orgNameMap();

        List<YearRow> rows = new ArrayList<>();
        for (PersonStatus s : repo.findAllByOrderByFillTimeDescIdDesc()) {
            if (!visibleTo(u, s)) {
                continue;
            }
            if (scope != null && !scope.equals(s.getOrgId())) {
                continue;
            }
            int days = intersectDays(s, yStart, yEnd);
            if (days <= 0) {
                continue;
            }
            Person p = persons.get(s.getPersonId());
            rows.add(new YearRow(s.getPersonId(), p == null ? "" : nvl(p.getName()),
                    p == null ? "" : nvl(p.getPosition()),
                    p == null ? null : p.getPersonType(),
                    s.getTypeCode(), s.getLocation(), s.getReason(),
                    s.getLeaveTime(), s.getReturnTime(), days,
                    reviewStatusOf(s), s.isBacked(), s.getOrgId()));
        }

        Map<String, Object> out = yearlyAggregate(y, rows, orgNames);
        return out;
    }

    /** 把明细行聚合成 §45.3 的返回结构（导出也复用同一份聚合，保证两边数字一致）。 */
    private Map<String, Object> yearlyAggregate(int y, List<YearRow> rows,
                                                Map<Long, String> orgNames) {
        Map<String, Integer> typeRecords = new LinkedHashMap<>();
        Map<String, Integer> typeDays = new LinkedHashMap<>();
        Map<String, java.util.Set<Long>> typePersons = new LinkedHashMap<>();
        for (String code : TYPES) {
            typeRecords.put(code, 0);
            typeDays.put(code, 0);
            typePersons.put(code, new java.util.HashSet<>());
        }

        List<String> buckets = List.of(PersonTypes.MANAGER, PersonTypes.STAFF, PERSON_TYPE_NONE);
        Map<String, Integer> ptRecords = new LinkedHashMap<>();
        Map<String, Integer> ptDays = new LinkedHashMap<>();
        Map<String, java.util.Set<Long>> ptPersons = new LinkedHashMap<>();
        for (String b : buckets) {
            ptRecords.put(b, 0);
            ptDays.put(b, 0);
            ptPersons.put(b, new java.util.HashSet<>());
        }
        // 类型 × 人员类别 交叉表由导出侧按明细重算（crossOf），这里不再重复维护

        java.util.Set<Long> allPersons = new java.util.HashSet<>();
        Map<Long, List<YearRow>> byPersonRows = new LinkedHashMap<>();
        int totalDays = 0;
        for (YearRow r : rows) {
            totalDays += r.days();
            String code = r.typeCode() == null ? "" : r.typeCode();
            String bucket = bucketOf(r.personType());
            typeRecords.merge(code, 1, Integer::sum);
            typeDays.merge(code, r.days(), Integer::sum);
            typePersons.computeIfAbsent(code, k -> new java.util.HashSet<>()).add(personKey(r));
            ptRecords.merge(bucket, 1, Integer::sum);
            ptDays.merge(bucket, r.days(), Integer::sum);
            ptPersons.get(bucket).add(personKey(r));
            allPersons.add(personKey(r));
            byPersonRows.computeIfAbsent(personKey(r), k -> new ArrayList<>()).add(r);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("records", rows.size());
        summary.put("persons", allPersons.size());
        summary.put("totalDays", totalDays);

        List<Map<String, Object>> byType = new ArrayList<>();
        for (String code : TYPES) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("typeCode", code);
            m.put("typeText", TYPE_TEXT.get(code));
            m.put("records", typeRecords.getOrDefault(code, 0));
            m.put("days", typeDays.getOrDefault(code, 0));
            m.put("persons", typePersons.getOrDefault(code, new java.util.HashSet<>()).size());
            byType.add(m);
        }

        List<Map<String, Object>> byPersonType = new ArrayList<>();
        for (String b : buckets) {
            int rec = ptRecords.getOrDefault(b, 0);
            // 管理人员/基层员工 恒定输出（前端画固定两行）；未分类只在有数据时补一行，免得空行干扰
            if (PERSON_TYPE_NONE.equals(b) && rec == 0) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("personType", b);
            m.put("personTypeText", PersonTypes.text(PERSON_TYPE_NONE.equals(b) ? null : b));
            m.put("persons", ptPersons.getOrDefault(b, new java.util.HashSet<>()).size());
            m.put("records", rec);
            m.put("days", ptDays.getOrDefault(b, 0));
            byPersonType.add(m);
        }

        List<Map<String, Object>> byPerson = new ArrayList<>();
        for (Map.Entry<Long, List<YearRow>> e : byPersonRows.entrySet()) {
            List<YearRow> list = e.getValue();
            YearRow first = list.get(0);
            int days = 0;
            for (YearRow r : list) {
                days += r.days();
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("personId", e.getKey());
            m.put("personName", first.personName());
            m.put("position", first.position());
            m.put("personType", first.personType());
            m.put("personTypeText", PersonTypes.text(first.personType()));
            m.put("orgName", orgNames.getOrDefault(first.orgId(), ""));
            m.put("records", list.size());
            m.put("days", days);
            List<Map<String, Object>> detail = new ArrayList<>();
            for (YearRow r : list) {
                Map<String, Object> dm = new LinkedHashMap<>();
                dm.put("typeCode", r.typeCode());
                dm.put("typeText", typeText(r.typeCode()));
                dm.put("location", r.location());
                dm.put("reason", r.reason());
                dm.put("leaveTime", formatTime(r.leaveTime()));
                dm.put("returnTime", formatTime(r.returnTime()));
                dm.put("days", r.days());
                detail.add(dm);
            }
            m.put("detail", detail);
            byPerson.add(m);
        }
        byPerson.sort((a, b) -> {
            int c = Integer.compare((Integer) b.get("days"), (Integer) a.get("days"));
            return c != 0 ? c : String.valueOf(a.get("personName")).compareTo(String.valueOf(b.get("personName")));
        });

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("year", y);
        out.put("summary", summary);
        out.put("byType", byType);
        out.put("byPersonType", byPersonType);
        out.put("byPerson", byPerson);
        return out;
    }

    /** 人员类别 → 统计桶（空 / 非法一律进「未分类」）。 */
    private static String bucketOf(String personType) {
        if (PersonTypes.MANAGER.equals(personType)) {
            return PersonTypes.MANAGER;
        }
        return PersonTypes.STAFF.equals(personType) ? PersonTypes.STAFF : PERSON_TYPE_NONE;
    }

    /** 同一人的聚合键：记录上的 person_id。 */
    private static Long personKey(YearRow r) {
        return r.personId();
    }

    /**
     * 单条记录与 {@code [yStart, yEnd]} 的**交集天数**（含首尾）。
     *
     * <p>{@code days = min(归队时间 or 今天, 当年12-31) - max(离队时间, 当年1-1) + 1}，按日期算；
     * 结果 &lt;= 0 返回 0（该记录不计入本年）。
     */
    static int intersectDays(PersonStatus s, LocalDate yStart, LocalDate yEnd) {
        if (s == null || s.getLeaveTime() == null) {
            return 0;
        }
        LocalDate from = s.getLeaveTime().toLocalDate();
        LocalDate to = s.getReturnTime() == null ? LocalDate.now() : s.getReturnTime().toLocalDate();
        if (to.isBefore(from)) {
            // 归队早于离队属于录入错误：按「当天来回」算 1 天，不静默丢弃
            to = from;
        }
        LocalDate start = from.isBefore(yStart) ? yStart : from;
        LocalDate end = to.isAfter(yEnd) ? yEnd : to;
        long d = java.time.temporal.ChronoUnit.DAYS.between(start, end) + 1;
        return d <= 0 ? 0 : (int) d;
    }

    /**
     * GET /api/person-status/yearly/export?year=&amp;orgId= → 两个 sheet：
     * 「统计」（类型 × 管理人员/基层员工 的人次与天数 + 合计行）、「明细」（12 列）。
     * 文件名 {@code 人员在位年度统计-<年份>-<单位>.xlsx}。
     */
    @Transactional(readOnly = true)
    public ExportFile yearlyExport(Integer year, Long orgId) {
        AuthContext.CurrentUser u = AuthContext.require();
        int y = year == null ? LocalDate.now().getYear() : year;
        Map<String, Object> data = yearly(year, orgId);
        Long scope = resolveReadOrg(u, orgId);
        String orgName = scope == null ? "全部" : orgNameMap().getOrDefault(scope, "未知单位");
        String fileName = "人员在位年度统计-" + y + "-" + orgName + ".xlsx";

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> byType = (List<Map<String, Object>>) data.get("byType");
        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) data.get("summary");

        // 明细行：重新算一遍比从 byPerson 展开更直接（byPerson 已按人聚合）
        List<YearRow> detail = yearlyRows(y, orgId);

        try (XSSFWorkbook wb = new XSSFWorkbook();
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            Styles st = new Styles(wb);
            writeStatSheet(wb, st, y, orgName, byType, summary, detail);
            writeDetailSheet(wb, st, detail);
            wb.write(bos);
            return new ExportFile(bos.toByteArray(), fileName);
        } catch (IOException e) {
            throw new BizException(BizException.SERVER_ERROR, "导出失败：" + e.getMessage());
        }
    }

    /** 与 {@link #yearly} 完全同口径的明细行（导出用）。 */
    private List<YearRow> yearlyRows(int y, Long orgId) {
        AuthContext.CurrentUser u = AuthContext.require();
        LocalDate yStart = LocalDate.of(y, 1, 1);
        LocalDate yEnd = LocalDate.of(y, 12, 31);
        Long scope = resolveReadOrg(u, orgId);
        Map<Long, Person> persons = personMap();
        List<YearRow> rows = new ArrayList<>();
        for (PersonStatus s : repo.findAllByOrderByFillTimeDescIdDesc()) {
            if (!visibleTo(u, s)) {
                continue;
            }
            if (scope != null && !scope.equals(s.getOrgId())) {
                continue;
            }
            int days = intersectDays(s, yStart, yEnd);
            if (days <= 0) {
                continue;
            }
            Person p = persons.get(s.getPersonId());
            rows.add(new YearRow(s.getPersonId(), p == null ? "" : nvl(p.getName()),
                    p == null ? "" : nvl(p.getPosition()),
                    p == null ? null : p.getPersonType(),
                    s.getTypeCode(), s.getLocation(), s.getReason(),
                    s.getLeaveTime(), s.getReturnTime(), days,
                    reviewStatusOf(s), s.isBacked(), s.getOrgId()));
        }
        rows.sort((a, b) -> {
            LocalDateTime x = a.leaveTime();
            LocalDateTime z = b.leaveTime();
            if (x == null && z == null) {
                return 0;
            }
            if (x == null) {
                return 1;
            }
            if (z == null) {
                return -1;
            }
            return x.compareTo(z);
        });
        return rows;
    }

    /** 「统计」sheet：类型 × 管理人员/基层员工 的人次与天数 + 合计行。 */
    private void writeStatSheet(XSSFWorkbook wb, Styles st, int y, String orgName,
                                List<Map<String, Object>> byType, Map<String, Object> summary,
                                List<YearRow> detail) {
        Sheet sheet = wb.createSheet("统计");
        String[] heads = {"在外类型", "管理人员人次", "管理人员天数", "基层员工人次", "基层员工天数",
                "未分类人次", "未分类天数", "人次合计", "天数合计"};
        Row title = sheet.createRow(0);
        Cell tc = title.createCell(0);
        tc.setCellValue("人员在位年度统计（" + y + " 年 · " + orgName + "）");
        tc.setCellStyle(st.head);
        for (int i = 1; i < heads.length; i++) {
            title.createCell(i).setCellStyle(st.head);
        }
        Row head = sheet.createRow(1);
        for (int i = 0; i < heads.length; i++) {
            Cell c = head.createCell(i);
            c.setCellValue(heads[i]);
            c.setCellStyle(st.head);
        }
        int[] widths = {4200, 3200, 3200, 3200, 3200, 3600, 3600, 3200, 3200};
        for (int i = 0; i < widths.length; i++) {
            sheet.setColumnWidth(i, widths[i]);
        }

        int rowIdx = 2;
        int[] totals = new int[7];
        for (Map<String, Object> m : byType) {
            String code = objStr(m.get("typeCode"));
            int[] off = crossOf(detail, code, PersonTypes.MANAGER);
            int[] sol = crossOf(detail, code, PersonTypes.STAFF);
            int[] non = crossOf(detail, code, PERSON_TYPE_NONE);
            int recSum = off[0] + sol[0] + non[0];
            int daySum = off[1] + sol[1] + non[1];
            Row row = sheet.createRow(rowIdx++);
            row.setHeight((short) 380);
            Cell nameCell = row.createCell(0);
            nameCell.setCellValue(objStr(m.get("typeText")));
            nameCell.setCellStyle(st.plain);
            int[] nums = {off[0], off[1], sol[0], sol[1], non[0], non[1], recSum, daySum};
            for (int i = 0; i < nums.length; i++) {
                Cell c = row.createCell(i + 1);
                c.setCellValue(nums[i]);
                c.setCellStyle(st.plain);
            }
            totals[0] += off[0];
            totals[1] += off[1];
            totals[2] += sol[0];
            totals[3] += sol[1];
            totals[4] += non[0];
            totals[5] += non[1];
            totals[6] += daySum;
        }

        Row sum = sheet.createRow(rowIdx);
        sum.setHeight((short) 400);
        Cell sumName = sum.createCell(0);
        sumName.setCellValue("合计");
        sumName.setCellStyle(st.head);
        int[] sumNums = {totals[0], totals[1], totals[2], totals[3], totals[4], totals[5],
                totals[0] + totals[2] + totals[4], totals[1] + totals[3] + totals[5]};
        for (int i = 0; i < sumNums.length; i++) {
            Cell c = sum.createCell(i + 1);
            c.setCellValue(sumNums[i]);
            c.setCellStyle(st.head);
        }
        sheet.createFreezePane(0, 2);
        log.debug("年度统计 sheet 写出：{} 年 {} 条汇总、{} 条明细、总天数 {}",
                y, byType.size(), detail.size(), summary.get("totalDays"));
    }

    /** 明细 sheet：契约 §45.4 的 12 列。 */
    private void writeDetailSheet(XSSFWorkbook wb, Styles st, List<YearRow> detail) {
        Sheet sheet = wb.createSheet("明细");
        String[] heads = {"姓名", "部职别", "人员类别", "在外类型", "在外地点", "具体原因",
                "离队时间", "归队时间", "天数", "审核状态", "归队状态", "填报单位"};
        Row head = sheet.createRow(0);
        for (int i = 0; i < heads.length; i++) {
            Cell c = head.createCell(i);
            c.setCellValue(heads[i]);
            c.setCellStyle(st.head);
        }
        int[] widths = {3200, 4800, 3000, 3600, 4800, 6400, 4200, 4200, 2400, 3200, 3200, 3600};
        for (int i = 0; i < widths.length; i++) {
            sheet.setColumnWidth(i, widths[i]);
        }
        Map<Long, String> orgNames = orgNameMap();
        int rowIdx = 1;
        for (YearRow r : detail) {
            Row row = sheet.createRow(rowIdx++);
            row.setHeight((short) 380);
            String[] vals = {r.personName(), r.position(), PersonTypes.excelText(r.personType()),
                    typeText(r.typeCode()), nvl(r.location()), nvl(r.reason()),
                    formatTime(r.leaveTime()), formatTime(r.returnTime()),
                    reviewText(r.reviewStatus()), r.backed() ? "已归队" : "未归队",
                    orgNames.getOrDefault(r.orgId(), "")};
            int at = 0;
            for (int i = 0; i < 12; i++) {
                Cell c = row.createCell(i);
                if (i == 8) {
                    // 天数写成数字，Excel 里能直接求和
                    c.setCellValue(r.days());
                } else {
                    c.setCellValue(vals[at++]);
                }
                c.setCellStyle(st.plain);
            }
        }
        sheet.createFreezePane(0, 1);
    }

    /** 交叉表取值：{人次, 天数}。 */
    private static int[] crossOf(List<YearRow> detail, String typeCode, String bucket) {
        int rec = 0;
        int days = 0;
        for (YearRow r : detail) {
            if (!typeCode.equals(r.typeCode())) {
                continue;
            }
            if (!bucket.equals(bucketOf(r.personType()))) {
                continue;
            }
            rec++;
            days += r.days();
        }
        return new int[]{rec, days};
    }

    // ==================== 内部工具 ====================

    /** 写权限：必须是 DEPT 且绑定了单位（中心/管理员/访客一律 403，契约 §37.1 / §37.3-1）。 */
    private AuthContext.CurrentUser requireUnitWriter() {
        AuthContext.CurrentUser u = AuthContext.require();
        if (u.isVisitor()) {
            throw new BizException(BizException.FORBIDDEN, AuthContext.GUEST_READONLY);
        }
        // §40：中心与管理員也可代任意单位录入/导入（原先是只读）
        boolean canWrite = u.isUnit() || u.isHq() || u.isAdmin();
        if (!canWrite) {
            throw new BizException(BizException.FORBIDDEN, "无权填写人员在位状态");
        }
        return u;
    }

    private void assertOwnOrg(AuthContext.CurrentUser u, PersonStatus s) {
        if (u.isHq() || u.isAdmin()) {
            return;
        }
        if (u.orgId() == null || !u.orgId().equals(s.getOrgId())) {
            throw new BizException(BizException.FORBIDDEN, "不能修改其它单位的在位状态记录");
        }
    }

    /**
     * §41.1 写入规则：部门/技术组提交或修改 → PENDING 且清空退回原因；
     * 中心/管理员提交或修改 → 直接 APPROVED（本人即审核方）。
     */
    private void applyReviewOnWrite(PersonStatus s, AuthContext.CurrentUser u) {
        LocalDateTime now = LocalDateTime.now();
        if (u.isUnit()) {
            s.setReviewStatus(PersonStatus.PENDING);
            s.setReviewedBy(null);
            s.setReviewedAt(null);
            s.setReviewNote(null);
            return;
        }
        s.setReviewStatus(PersonStatus.APPROVED);
        s.setReviewedBy(u.userId());
        s.setReviewedAt(now);
        s.setReviewNote(null);
    }

    /**
     * 可见性（§46 覆盖 §41.2）：**各级只看自己**，与审核状态无关。
     * <ul>
     *   <li>HQ / ADMIN / 中心级访客 → 全部单位</li>
     *   <li>DEPT / 部门级访客 → 只有 {@code 记录.org_id == 账号.org_id}，别单位记录无论审核状态一律不可见</li>
     * </ul>
     * 「已通过所有人可见」已作废：审核通过的意义变为「中心能看到、并计入在位率」。
     * 中心级访客与 HQ 同口径（{@link ScopeService#isHqLevel}，与 §33.1 读范围一致）。
     */
    public boolean visibleTo(AuthContext.CurrentUser u, PersonStatus s) {
        if (u == null) {
            return false;
        }
        if (scopeService.isHqLevel(u)) {
            return true;
        }
        return u.orgId() != null && u.orgId().equals(s.getOrgId());
    }

    /** 供 {@code PersonService} 的人员列表/导出复用同一套审核可见性口径。 */
    public boolean visibleToCurrent(PersonStatus s) {
        return visibleTo(AuthContext.get(), s);
    }

    /** 空值按 APPROVED 兜底（升级前的存量记录）。 */
    public static String reviewStatusOf(PersonStatus s) {
        String v = s == null ? null : s.getReviewStatus();
        return (v == null || v.isBlank()) ? PersonStatus.APPROVED : v;
    }

    private static String reviewText(String reviewStatus) {
        return reviewStatus == null ? null : REVIEW_TEXT.getOrDefault(reviewStatus, reviewStatus);
    }

    /** 筛选值：PENDING/APPROVED/REJECTED 或中文「待审核/已通过/已退回」；空 = 全部。 */
    private String parseReviewStatusOrNull(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String v = text.trim();
        String upper = v.toUpperCase(Locale.ROOT);
        if (REVIEW_TEXT.containsKey(upper)) {
            return upper;
        }
        for (Map.Entry<String, String> e : REVIEW_TEXT.entrySet()) {
            if (e.getValue().equals(v)) {
                return e.getKey();
            }
        }
        throw new BizException(BizException.BAD_REQUEST,
                "reviewStatus 非法：" + v + "，只能是 PENDING / APPROVED / REJECTED");
    }

    /** §44.4：归队状态筛选 —— {@code "0"}(默认,在队) / {@code "1"}(已归队) / {@code null}(全部)。 */
    private String parseBackedOrNull(String text) {
        if (text == null) {
            return "0";
        }
        String v = text.trim();
        if (v.isEmpty()) {
            return "0";
        }
        String lower = v.toLowerCase(Locale.ROOT);
        if ("all".equals(lower) || "全部".equals(v)) {
            return null;
        }
        if ("1".equals(v) || "已归队".equals(v)) {
            return "1";
        }
        if ("0".equals(v) || "在队".equals(v) || "未归队".equals(v)) {
            return "0";
        }
        throw new BizException(BizException.BAD_REQUEST,
                "backed 非法：" + v + "，只能是 0 / 1 / all");
    }

    private static boolean backedMatches(PersonStatus s, String filter) {
        if (filter == null) {
            return true;
        }
        return "1".equals(filter) == s.isBacked();
    }

    /**
     * §50.1：相位筛选 —— {@code active}(默认，现在有变动) / {@code upcoming}(未到时间) /
     * {@code all}(不按相位过滤)；空 = active。非法值 400。
     */
    private String parsePhaseOrNull(String text) {
        if (text == null || text.isBlank()) {
            return PHASE_ACTIVE;
        }
        String v = text.trim();
        String lower = v.toLowerCase(Locale.ROOT);
        if (PHASE_ACTIVE.equals(lower) || "现在有变动".equals(v)) {
            return PHASE_ACTIVE;
        }
        if (PHASE_UPCOMING.equals(lower) || "未到时间".equals(v)) {
            return PHASE_UPCOMING;
        }
        if (PHASE_ALL.equals(lower) || "全部".equals(v)) {
            return PHASE_ALL;
        }
        throw new BizException(BizException.BAD_REQUEST,
                "phase 非法：" + v + "，只能是 active / upcoming / all");
    }

    /**
     * §50.1 口径（只比日期，忽略时分）：
     * <ul>
     *   <li><b>现在有变动</b>：未归队确认 且 离队时间 &lt;= 今天 且（归队时间为空 或 &gt; 今天）</li>
     *   <li><b>未到时间</b>：未归队确认 且 离队时间 &gt; 今天</li>
     *   <li>离队时间为空 → 无法判定，只在 {@code all} 出现</li>
     * </ul>
     */
    private static boolean phaseMatches(PersonStatus s, String phase, LocalDate today) {
        if (phase == null || PHASE_ALL.equals(phase)) {
            return true;
        }
        if (s.isBacked()) {
            return false;
        }
        if (s.getLeaveTime() == null) {
            return false;
        }
        LocalDate leaveDay = s.getLeaveTime().toLocalDate();
        if (PHASE_UPCOMING.equals(phase)) {
            return leaveDay.isAfter(today);
        }
        // §50.1 修正：active = 未归队确认 且 离队时间 <= 今天，**不再看归队时间**。
        // 原因：归队必须手动「归队确认」才离开列表（§44.3），若 active 排除「归队时间已过」的记录，
        // 则「今日归队（RED）」和「归队日已过但仍未确认」的人在两档里都不出现，
        // 用户永远点不到「归队确认」按钮 —— 功能性缺陷。
        return !leaveDay.isAfter(today);
    }

    private Person requirePersonOfOwnOrg(AuthContext.CurrentUser u, Long personId) {        Person p = personRepo.findById(personId)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "人员不存在：" + personId));
        if (Boolean.TRUE.equals(p.getDeleted())) {
            throw new BizException(BizException.BAD_REQUEST, "该人员已从名册删除，不能再填报");
        }
        // §40：部门/技术组只能选本单位人员；中心/管理员不受限（单位由所选人员决定）
        if (u.isUnit() && (u.orgId() == null || !u.orgId().equals(p.getOrgId()))) {
            throw new BizException(BizException.FORBIDDEN, "本单位只能填写本单位人员的在位状态");
        }
        return p;
    }

    private Long resolveReadOrg(AuthContext.CurrentUser u, Long requestedOrgId) {
        Long scope = scopeService.readOrgId(u);
        return scope == null ? requestedOrgId : scope;
    }

    /** 写接口的字段落库：`create=true` 时 type_code 必填。 */
    private void apply(PersonStatus s, Map<String, Object> body, boolean create) {
        String t = Json.str(body, "typeCode", "type_code", "type", "在外类型");
        if (t != null) {
            String v = t.trim();
            if (!v.isEmpty()) {
                String code = TEXT_TYPE.get(v) == null ? TEXT_TYPE.get(v.toUpperCase(Locale.ROOT)) : TEXT_TYPE.get(v);
                if (code == null) {
                    throw new BizException(BizException.BAD_REQUEST, "type_code 非法：" + v
                            + "，只能是 " + String.join("/", TYPES));
                }
                s.setTypeCode(code);
                s.setCategory(TYPE_CATEGORY.get(code));
            }
        }
        if (create && s.getTypeCode() == null) {
            throw new BizException(BizException.BAD_REQUEST, "请选择在外类型（typeCode，只能是 "
                    + String.join("/", TYPES) + "）");
        }
        String v = Json.str(body, "location", "在外地点");
        if (v != null) {
            s.setLocation(v.isBlank() ? null : clip(v, MAX_LOCATION));
        }
        v = Json.str(body, "reason", "具体原因");
        if (v != null) {
            s.setReason(v.isBlank() ? null : clip(v, MAX_REASON));
        }
        v = Json.str(body, "phone", "联系电话");
        if (v != null) {
            s.setPhone(v.isBlank() ? null : clip(v, MAX_PHONE));
        }
        v = Json.str(body, "manager", "管理责任人");
        if (v != null) {
            s.setManager(v.isBlank() ? null : clip(v, MAX_MANAGER));
        }
        v = Json.str(body, "remark", "备注");
        if (v != null) {
            s.setRemark(v.isBlank() ? null : clip(v, MAX_REMARK));
        }
        v = Json.str(body, "leaveTime", "leave_time", "离队时间");
        if (v != null) {
            s.setLeaveTime(v.isBlank() ? null : parseTime(v, "离队时间"));
        }
        v = Json.str(body, "returnTime", "return_time", "归队时间");
        if (v != null) {
            s.setReturnTime(v.isBlank() ? null : parseTime(v, "归队时间"));
        }
        v = Json.str(body, "fillTime", "fill_time", "填写时间");
        if (v != null && !v.isBlank()) {
            s.setFillTime(parseTime(v, "填写时间"));
        }
    }

    /** 时间解析：支持 yyyy-MM-dd HH:mm(:ss) / ISO / yyyy-MM-dd（补 00:00，§38.5）。 */
    private LocalDateTime parseTime(String text, String label) {
        String v = text == null ? "" : text.trim();
        if (v.isEmpty()) {
            return null;
        }
        for (DateTimeFormatter f : TIME_FORMATS) {
            try {
                return LocalDateTime.parse(v, f);
            } catch (RuntimeException ignored) {
                // 换下一种格式
            }
        }
        for (DateTimeFormatter f : DATE_FORMATS) {
            try {
                return LocalDate.parse(v, f).atStartOfDay();
            } catch (RuntimeException ignored) {
                // 换下一种格式
            }
        }
        throw new BizException(BizException.BAD_REQUEST,
                label + "无法识别：" + v + "，请用 2026-11-11 08:30 或 2026-11-11 这种格式");
    }

    private LocalDate parseDateOrNull(String text, String field) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String v = text.trim();
        for (DateTimeFormatter f : DATE_FORMATS) {
            try {
                return LocalDate.parse(v, f);
            } catch (RuntimeException ignored) {
                // 换下一种格式
            }
        }
        throw new BizException(BizException.BAD_REQUEST, "日期筛选值（" + field + "）无法识别：" + v);
    }

    /** 筛选用的分类值：接受 IN_PLACE/ABSENT 与中文「在位/不在位」；空 = 全部。 */
    private String parseCategoryOrNull(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String v = text.trim();
        if (PersonStatus.IN_PLACE.equalsIgnoreCase(v) || "在位".equals(v)) {
            return PersonStatus.IN_PLACE;
        }
        if (PersonStatus.ABSENT.equalsIgnoreCase(v) || "不在位".equals(v)) {
            return PersonStatus.ABSENT;
        }
        throw new BizException(BizException.BAD_REQUEST,
                "category 非法：" + v + "，只能是 IN_PLACE / ABSENT");
    }

    /** 筛选用的类型值：支持逗号分隔多值。 */
    private List<String> parseTypeCodes(String text) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return out;
        }
        for (String part : text.split(",")) {
            String v = part.trim();
            if (v.isEmpty()) {
                continue;
            }
            String code = TEXT_TYPE.get(v) == null ? TEXT_TYPE.get(v.toUpperCase(Locale.ROOT)) : TEXT_TYPE.get(v);
            if (code == null) {
                throw new BizException(BizException.BAD_REQUEST, "typeCode 非法：" + v
                        + "，只能是 " + String.join("/", TYPES));
            }
            if (!out.contains(code)) {
                out.add(code);
            }
        }
        return out;
    }

    /** 单条导入的类型值 → code（空或无法识别都 400，由调用方转成该行的 errors）。 */
    private String requireType(String cell) {
        String v = cell == null ? "" : cell.trim();
        if (v.isEmpty()) {
            throw new BizException(BizException.BAD_REQUEST, "在外类型为空");
        }
        String code = TEXT_TYPE.get(v) == null ? TEXT_TYPE.get(v.toUpperCase(Locale.ROOT)) : TEXT_TYPE.get(v);
        if (code == null) {
            throw new BizException(BizException.BAD_REQUEST, "在外类型无法识别：" + v
                    + "（可用：出差/借调/探亲休假/学习培训/住院 或 " + String.join("/", TYPES) + "）");
        }
        return code;
    }

    /** 日期范围筛选的锚点：离队时间优先，没有就退回填写时间。 */
    private LocalDate anchorDate(PersonStatus s) {
        if (s.getLeaveTime() != null) {
            return s.getLeaveTime().toLocalDate();
        }
        return s.getFillTime() == null ? null : s.getFillTime().toLocalDate();
    }

    /**
     * 整行配色（§44.1，覆盖 §38.4）：{@code return_time} 的**日期 = 今天 → RED（今日归队）**、
     * {@code leave_time} 的**日期 = 明天 → YELLOW（明日离队）**，两者都命中时 **RED 优先**，其它 null。
     * 时间部分不参与比较（只比日期）。§39：人员列表复用同一套口径。
     *
     * <p>§45 补充：**已归队确认（{@code backed=1}）的历史记录一律 null**——不再按日期显示红/黄，
     * 免得翻历史时旧记录被误标成「今日归队 / 明日离队」。
     */
    public String rowColorOf(PersonStatus s) {
        return rowColor(s);
    }

    private String rowColor(PersonStatus s) {
        if (s == null || s.isBacked()) {
            return null;
        }
        LocalDate today = LocalDate.now();
        LocalDate tomorrow = today.plusDays(1);
        LocalDate leave = s.getLeaveTime() == null ? null : s.getLeaveTime().toLocalDate();
        LocalDate back = s.getReturnTime() == null ? null : s.getReturnTime().toLocalDate();
        if (today.equals(back)) {
            return RED;
        }
        if (tomorrow.equals(leave)) {
            return YELLOW;
        }
        return null;
    }

    private Map<String, Object> view(PersonStatus s, Person p, Map<Long, String> orgNames,
                                     Map<Long, String> userNames) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("personName", p == null ? "" : p.getName());
        m.put("position", p == null ? "" : p.getPosition());
        m.put("orgName", orgNames.getOrDefault(s.getOrgId(), ""));
        m.put("category", s.getCategory());
        m.put("categoryText", categoryText(s.getCategory()));
        m.put("typeCode", s.getTypeCode());
        m.put("typeText", typeText(s.getTypeCode()));
        m.put("location", s.getLocation());
        m.put("reason", s.getReason());
        m.put("leaveTime", formatTime(s.getLeaveTime()));
        m.put("returnTime", formatTime(s.getReturnTime()));
        m.put("fillTime", formatTime(s.getFillTime()));
        m.put("phone", s.getPhone());
        m.put("manager", s.getManager());
        m.put("remark", s.getRemark());
        m.put("filledByName", s.getFilledBy() == null ? null : userNames.get(s.getFilledBy()));
        m.put("reviewStatus", reviewStatusOf(s));
        m.put("reviewStatusText", reviewText(reviewStatusOf(s)));
        m.put("reviewNote", s.getReviewNote());
        m.put("reviewedByName", s.getReviewedBy() == null ? null : userNames.get(s.getReviewedBy()));
        m.put("reviewedAt", formatTime(s.getReviewedAt()));
        m.put("rowColor", rowColor(s));
        // §44.2 / §44.3 归队确认：backed=1 表示已归队，默认列表不含
        m.put("backed", s.isBacked());
        m.put("backedStatusText", s.isBacked() ? "已归队" : "未归队");
        m.put("backedAt", formatTime(s.getBackedAt()));
        m.put("backedByName", s.getBackedBy() == null ? null : userNames.get(s.getBackedBy()));
        m.put("updatedAt", DateParser.format(s.getUpdatedAt()));
        m.put("id", s.getId());
        m.put("personId", s.getPersonId());
        m.put("orgId", s.getOrgId());
        m.put("filledBy", s.getFilledBy());
        m.put("createdAt", DateParser.format(s.getCreatedAt()));
        return m;
    }

    private List<Map<String, Object>> typeOptions() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String code : TYPES) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("value", code);
            m.put("label", TYPE_TEXT.get(code));
            m.put("category", TYPE_CATEGORY.get(code));
            out.add(m);
        }
        return out;
    }

    private static Map<String, Object> categoryOption(String code) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("value", code);
        m.put("label", CATEGORY_TEXT.get(code));
        return m;
    }

    private static String categoryText(String category) {
        return category == null ? null : CATEGORY_TEXT.getOrDefault(category, category);
    }

    private static String typeText(String typeCode) {
        return typeCode == null ? null : TYPE_TEXT.getOrDefault(typeCode, typeCode);
    }

    private static String formatTime(LocalDateTime t) {
        return t == null ? null : t.format(OUT_TIME);
    }

    /** 导入「一字未变」判定用指纹：只含可写字段，时间按分钟粒度比较（导出就是分钟粒度）。 */
    private static String fingerprint(PersonStatus s) {
        return String.join("\u0001",
                nvl(s.getTypeCode()), nvl(s.getCategory()), nvl(s.getLocation()),
                nvl(s.getReason()),
                formatTime(s.getLeaveTime()), formatTime(s.getReturnTime()),
                nvl(s.getPhone()), nvl(s.getManager()), nvl(s.getRemark()));
    }

    private Map<Long, Person> personMap() {
        Map<Long, Person> m = new HashMap<>();
        for (Person p : personRepo.findAll()) {
            m.put(p.getId(), p);
        }
        return m;
    }

    private Map<Long, String> orgNameMap() {
        Map<Long, String> m = new LinkedHashMap<>();
        for (Org o : orgRepo.findAllByOrderBySortNoAscIdAsc()) {
            m.put(o.getId(), o.getName());
        }
        return m;
    }

    private Map<Long, String> userNameMap() {
        Map<Long, String> m = new HashMap<>();
        for (SysUser su : userRepo.findAllByOrderByIdAsc()) {
            m.put(su.getId(), su.getUsername());
        }
        return m;
    }

    private static void addError(List<Map<String, Object>> errors, int row, String reason) {
        if (errors.size() >= 200) {
            return;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("row", row);
        m.put("reason", reason);
        errors.add(m);
    }

    private static String objStr(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    private static String nvl(String v) {
        return v == null ? "" : v;
    }

    private static boolean notBlank(String v) {
        return v != null && !v.isBlank();
    }

    private static String clip(String v, int max) {
        String s = v.trim();
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static CellStyle styleOf(Styles st, String rowColor) {
        if (YELLOW.equals(rowColor)) {
            return st.yellow;
        }
        if (RED.equals(rowColor)) {
            return st.red;
        }
        return st.plain;
    }

    /** 导出用的最小样式集（表头 / 常规行 / 黄行 / 红行）。配色用显式 RGB，Excel 与 openpyxl 都能读。 */
    private static final class Styles {
        private static final byte[] YELLOW_FILL = {(byte) 0xFF, (byte) 0xFF, (byte) 0x00};
        private static final byte[] RED_FILL = {(byte) 0xFF, (byte) 0xC7, (byte) 0xCE};
        private static final byte[] RED_FONT = {(byte) 0xC0, (byte) 0x00, (byte) 0x00};

        final CellStyle head;
        final CellStyle plain;
        final CellStyle yellow;
        final CellStyle red;

        Styles(XSSFWorkbook wb) {
            Font hf = wb.createFont();
            hf.setBold(true);
            hf.setFontHeightInPoints((short) 11);
            head = wb.createCellStyle();
            head.setFont(hf);
            head.setAlignment(HorizontalAlignment.CENTER);
            head.setVerticalAlignment(VerticalAlignment.CENTER);
            ((XSSFCellStyle) head).setFillForegroundColor(
                    new XSSFColor(new byte[]{(byte) 0xD9, (byte) 0xD9, (byte) 0xD9}, null));
            head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            head.setBorderBottom(BorderStyle.THIN);

            plain = base(wb, null, null);
            yellow = base(wb, YELLOW_FILL, null);
            red = base(wb, RED_FILL, RED_FONT);
        }

        private static CellStyle base(XSSFWorkbook wb, byte[] fillRgb, byte[] fontRgb) {
            CellStyle cs = wb.createCellStyle();
            cs.setVerticalAlignment(VerticalAlignment.CENTER);
            cs.setBorderBottom(BorderStyle.HAIR);
            if (fillRgb != null) {
                ((XSSFCellStyle) cs).setFillForegroundColor(new XSSFColor(fillRgb, null));
                cs.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            }
            if (fontRgb != null) {
                XSSFFont f = wb.createFont();
                f.setColor(new XSSFColor(fontRgb, null));
                cs.setFont(f);
            }
            return cs;
        }
    }
}
