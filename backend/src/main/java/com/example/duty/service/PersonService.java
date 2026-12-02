package com.example.duty.service;

import com.example.duty.common.AuthContext;
import com.example.duty.common.BizException;
import com.example.duty.common.Json;
import com.example.duty.common.PersonTypes;
import com.example.duty.common.ScopeService;
import com.example.duty.entity.Org;
import com.example.duty.entity.Person;
import com.example.duty.entity.PersonColumn;
import com.example.duty.entity.PersonExtra;
import com.example.duty.entity.PersonStatus;
import com.example.duty.repo.OrgRepository;
import com.example.duty.repo.PersonColumnRepository;
import com.example.duty.repo.PersonExtraRepository;
import com.example.duty.repo.PersonRepository;
import com.example.duty.repo.PersonStatusRepository;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 人员信息（名册）——增补 v2 §37.2 / §37.4。
 *
 * <p>权限：读 —— ADMIN / HQ / DEPT / GUEST 都可（访客只读由拦截器统一收口）；
 * 写 —— 人员增删改与导入：ADMIN / HQ / DEPT（增补 v2 §47.1，DEPT 只能动本单位）；
 * 列定义（自定义列增删改）：**仅 ADMIN / HQ**（列定义全局共享，无单位归属，见 {@link PersonColumn}）；
 * 访客一律被闸门拦。
 *
 * <p>数据范围：中心/管理员看全部单位；部门/技术组（及部门级访客）只看本单位。
 *
 * <p>列定义：固定列 = 契约 37.2 的 15 个字段 + 渲染用「序号」，由 {@link #FIXED_COLUMNS} 常量定义
 * （不可增删、不可改名）；自定义列存 {@code person_column}，值存 {@code person_extra}。
 * 导出的表头 = 固定列 + 自定义列，导入按**列名**匹配（容忍列顺序变化）。
 */
@Service
public class PersonService {

    private static final Logger log = LoggerFactory.getLogger(PersonService.class);

    private static final String XLSX_MIME =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    /** 各列上限，与表结构一致 */
    private static final int MAX_ID_CARD = 64;
    private static final int MAX_NAME = 64;
    private static final int MAX_POSITION = 128;
    private static final int MAX_SMALL = 32;
    private static final int MAX_MID = 64;
    private static final int MAX_LONG = 128;
    private static final int MAX_REMARK = 1000;
    private static final int MAX_EXTRA_VALUE = 500;

    /** 导入错误明细上限，避免异常文件把响应撑爆 */
    private static final int MAX_IMPORT_ERRORS = 200;

    /** 契约 37.2 的固定列（顺序即表格/导出顺序；「序号」是渲染行号，单独处理）。 */
    public record FixedColumn(String key, String label) {
    }

    public static final List<FixedColumn> FIXED_COLUMNS = List.of(
            new FixedColumn("idCard", "证件号"),
            new FixedColumn("name", "姓名"),
            new FixedColumn("position", "部职别"),
            new FixedColumn("personType", "人员类别"),
            new FixedColumn("gender", "性别"),
            new FixedColumn("politics", "政治面貌"),
            new FixedColumn("nativePlace", "籍贯"),
            new FixedColumn("nation", "民族"),
            new FixedColumn("birthMonth", "出生年月"),
            new FixedColumn("partyJoin", "入党(团)时间"),
            new FixedColumn("education", "文化程度"),
            new FixedColumn("rankGrade", "军衔等级"),
            new FixedColumn("dutyLevel", "职务层级"),
            new FixedColumn("treatment", "待遇级别及时间"),
            new FixedColumn("school", "毕业院校"),
            new FixedColumn("remark", "备注"));

    /** 序号列的显示名 */
    private static final String STATUS_LABEL = "当前状态";
    private static final String SEQ_LABEL = "序号";

    /** 单位列：仅在跨单位导出时出现（否则同一份导出无法在别的单位导入） */
    private static final String ORG_LABEL = "单位";

    /** 导出的特殊列 key（§47.3：与 {@code GET /api/persons/columns} 的 key 口径一致，额外支持 org/status） */
    private static final String SEQ_KEY = "seq";
    private static final String ORG_KEY = "org";
    private static final String STATUS_KEY = "status";

    /** 导入时兼容的证件号表头写法 */
    private static final Set<String> ID_CARD_HEADERS =
            Set.of("证件号", "证件号码", "身份证号", "身份证号码");

    /** 导入时兼容的「人员类别」表头写法（§42.4） */
    private static final List<String> PERSON_TYPE_HEADERS =
            List.of("人员类别", "人员类型", "personType");

    public record ExportFile(byte[] bytes, String fileName) {
    }

    private final PersonRepository personRepo;
    private final PersonColumnRepository columnRepo;
    private final PersonExtraRepository extraRepo;
    private final PersonStatusRepository statusRepo;
    private final PersonStatusService statusService;
    private final OrgRepository orgRepo;
    private final ScopeService scopeService;
    private final LogService logService;

    public PersonService(PersonRepository personRepo, PersonColumnRepository columnRepo,
                         PersonExtraRepository extraRepo, PersonStatusRepository statusRepo,
                         PersonStatusService statusService,
                         OrgRepository orgRepo, ScopeService scopeService, LogService logService) {
        this.personRepo = personRepo;
        this.columnRepo = columnRepo;
        this.extraRepo = extraRepo;
        this.statusRepo = statusRepo;
        this.statusService = statusService;
        this.orgRepo = orgRepo;
        this.scopeService = scopeService;
        this.logService = logService;
    }

    // ==================== 列定义 ====================

    /** 固定列 + 自定义列（前端「列设置」与导出/导入表头共用这一份）。 */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> listColumns() {
        AuthContext.require();
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, Object> seq = new LinkedHashMap<>();
        seq.put("id", null);
        seq.put("key", "seq");
        seq.put("label", SEQ_LABEL);
        seq.put("isCustom", false);
        seq.put("displayOnly", true);
        seq.put("visibleDefault", true);
        seq.put("sortNo", 0);
        out.add(seq);
        int sort = 1;
        for (FixedColumn c : FIXED_COLUMNS) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", null);
            m.put("key", c.key());
            m.put("label", c.label());
            m.put("isCustom", false);
            m.put("displayOnly", false);
            m.put("visibleDefault", true);
            m.put("sortNo", sort++);
            out.add(m);
        }
        for (PersonColumn c : columnRepo.findAllByOrderBySortNoAscIdAsc()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.getId());
            m.put("key", c.getColKey());
            m.put("label", c.getColLabel());
            m.put("isCustom", true);
            m.put("displayOnly", false);
            m.put("visibleDefault", !Boolean.FALSE.equals(c.getVisibleDefault()));
            m.put("sortNo", c.getSortNo());
            out.add(m);
        }
        return out;
    }

    /** 新增自定义列（中心/管理员）。列键可给可省，省了自动生成。 */
    @Transactional
    public Map<String, Object> createColumn(Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.require();
        assertColumnWrite(u);
        String label = trim(Json.str(body, "colLabel", "label", "name"), MAX_MID);
        if (label == null) {
            throw new BizException(BizException.BAD_REQUEST, "列名不能为空");
        }
        if (columnRepo.existsByColLabel(label) || FIXED_LABELS.contains(label)) {
            throw new BizException(BizException.CONFLICT, "列名已存在：" + label);
        }
        String key = trim(Json.str(body, "colKey", "key"), MAX_MID);
        if (key == null) {
            key = "c_" + System.currentTimeMillis();
        } else if (!key.matches("[A-Za-z][A-Za-z0-9_]{0,31}")) {
            throw new BizException(BizException.BAD_REQUEST, "列键只能用字母开头的字母/数字/下划线：" + key);
        }
        if (columnRepo.existsByColKey(key) || FIXED_KEYS.contains(key)) {
            throw new BizException(BizException.CONFLICT, "列键已存在：" + key);
        }
        PersonColumn c = new PersonColumn();
        c.setOrgId(u.orgId());
        c.setColKey(key);
        c.setColLabel(label);
        c.setVisibleDefault(!Boolean.FALSE.equals(Json.raw(body, "visibleDefault", "visible")));
        c.setSortNo(columnRepo.findAllByOrderBySortNoAscIdAsc().size() + 1);
        c.setIsCustom(Boolean.TRUE);
        LocalDateTime now = LocalDateTime.now();
        c.setCreatedAt(now);
        c.setUpdatedAt(now);
        columnRepo.save(c);
        logService.write(u.userId(), u.username(), "PERSON_COLUMN_CREATE", "person_column",
                "新增自定义列 " + label + "(" + key + ")");
        log.info("新增人员自定义列 {}（{}）", label, key);
        return columnView(c);
    }

    /** 修改自定义列（只允许改列名 / 默认可见 / 排序，列键不可变）。 */
    @Transactional
    public Map<String, Object> updateColumn(Long id, Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.require();
        assertColumnWrite(u);
        PersonColumn c = columnRepo.findById(id)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "列不存在：" + id));
        String label = trim(Json.str(body, "colLabel", "label", "name"), MAX_MID);
        if (label != null && !label.equals(c.getColLabel())) {
            if (columnRepo.existsByColLabel(label) || FIXED_LABELS.contains(label)) {
                throw new BizException(BizException.CONFLICT, "列名已存在：" + label);
            }
            c.setColLabel(label);
        }
        Object visible = Json.raw(body, "visibleDefault", "visible");
        if (visible != null) {
            c.setVisibleDefault(parseBool(visible));
        }
        Long sortNo = Json.lng(body, "sortNo");
        if (sortNo != null) {
            c.setSortNo(sortNo.intValue());
        }
        c.setUpdatedAt(LocalDateTime.now());
        columnRepo.save(c);
        return columnView(c);
    }

    /** 删除自定义列（连同该列已填的值一起删；固定列不可删）。 */
    @Transactional
    public void deleteColumn(Long id) {
        AuthContext.CurrentUser u = AuthContext.require();
        assertColumnWrite(u);
        PersonColumn c = columnRepo.findById(id)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "列不存在：" + id));
        extraRepo.deleteByColKey(c.getColKey());
        columnRepo.delete(c);
        logService.write(u.userId(), u.username(), "PERSON_COLUMN_DELETE", "person_column",
                "删除自定义列 " + c.getColLabel() + "(" + c.getColKey() + ")");
    }

    private Map<String, Object> columnView(PersonColumn c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId());
        m.put("key", c.getColKey());
        m.put("label", c.getColLabel());
        m.put("isCustom", true);
        m.put("displayOnly", false);
        m.put("visibleDefault", !Boolean.FALSE.equals(c.getVisibleDefault()));
        m.put("sortNo", c.getSortNo());
        return m;
    }

    private static final Set<String> FIXED_KEYS =
            FIXED_COLUMNS.stream().map(FixedColumn::key).collect(java.util.stream.Collectors.toSet());
    private static final Set<String> FIXED_LABELS =
            FIXED_COLUMNS.stream().map(FixedColumn::label).collect(java.util.stream.Collectors.toSet());

    // ==================== 人员 ====================

    /**
     * 列表：按组织 + 关键字（姓名/证件号/部职别）+ 人员类别（§42.3）筛选，分页。
     * 返回 {@code {items, total, page, size}}；每条带 {@code extras}（自定义列值）。
     */
    @Transactional(readOnly = true)
    public Map<String, Object> list(Long orgId, String keyword, String personType,
                                    Integer page, Integer size) {
        AuthContext.CurrentUser u = AuthContext.require();
        Long scope = resolveReadOrg(u, orgId);
        String kw = keyword == null ? null : keyword.trim().toLowerCase();
        String typeFilter = PersonTypes.parseFilter(personType);

        List<Person> all = new ArrayList<>();
        for (Person p : personRepo.findByDeletedOrderBySortNoAscIdAsc(Boolean.FALSE)) {
            if (scope != null && !scope.equals(p.getOrgId())) {
                continue;
            }
            if (kw != null && !kw.isEmpty() && !match(p, kw)) {
                continue;
            }
            if (!PersonTypes.matches(typeFilter, p.getPersonType())) {
                continue;
            }
            all.add(p);
        }
        Map<Long, String> orgNames = orgNameMap();
        Map<Long, List<PersonExtra>> extras = extrasByPerson(
                all.stream().map(Person::getId).toList());
        Map<Long, PersonStatus> latestStatus = latestStatusByPerson(
                all.stream().map(Person::getId).toList());

        int p = page == null || page < 1 ? 1 : page;
        int s = size == null || size < 1 ? Math.max(all.size(), 1) : Math.min(size, 1000);
        int from = Math.min((p - 1) * s, all.size());
        int to = Math.min(from + s, all.size());
        List<Map<String, Object>> items = new ArrayList<>(to - from);
        int seq = from + 1;
        for (Person person : all.subList(from, to)) {
            items.add(view(person, seq++, orgNames, extras.getOrDefault(person.getId(), List.of()),
                    latestStatus.get(person.getId())));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", all.size());
        out.put("page", p);
        out.put("size", s);
        return out;
    }

    /** 新增人员（中心/管理员）。{@code id_card} 单位内唯一。未传 personType 时按部职别推断（§42.2）。 */
    @Transactional
    public Map<String, Object> create(Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.require();
        assertPersonWrite(u);
        Long orgId = targetOrg(u, Json.lng(body, "orgId"));
        Person p = new Person();
        p.setOrgId(orgId);
        applyFixed(p, body);
        if (!hasPersonTypeKey(body)) {
            p.setPersonType(PersonTypes.infer(p.getPosition()));
        }
        if (p.getName() == null && p.getIdCard() == null) {
            throw new BizException(BizException.BAD_REQUEST, "姓名和证件号不能同时为空");
        }
        if (p.getIdCard() != null) {
            personRepo.findByOrgIdAndIdCardAndDeleted(orgId, p.getIdCard(), Boolean.FALSE)
                    .ifPresent(x -> {
                        throw new BizException(BizException.CONFLICT,
                                "该单位已存在证件号 " + p.getIdCard() + " 的人员（" + x.getName() + "），"
                                        + "请改走编辑或导入更新");
                    });
        }
        p.setSortNo(personRepo.maxSortNo(orgId) + 1);
        p.setDeleted(Boolean.FALSE);
        LocalDateTime now = LocalDateTime.now();
        p.setCreatedAt(now);
        p.setUpdatedAt(now);
        personRepo.save(p);
        saveExtras(p.getId(), body);
        logService.write(u.userId(), u.username(), "PERSON_CREATE", "person",
                "新增人员 " + nvl(p.getName()) + "（证件号 " + nvl(p.getIdCard()) + "）");
        log.info("新增人员 #{} 「{}」orgId={}", p.getId(), p.getName(), orgId);
        return detail(p.getId());
    }

    /** 编辑人员（中心/管理员任意单位；DEPT 只能本单位，§47.1）。 */
    @Transactional
    public Map<String, Object> update(Long id, Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.require();
        assertPersonWrite(u);
        Person p = personRepo.findByIdAndDeleted(id, Boolean.FALSE)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "人员不存在：" + id));
        assertCanTouch(u, p);
        Long orgId = Json.lng(body, "orgId");
        if (orgId != null && !orgId.equals(p.getOrgId())) {
            p.setOrgId(targetOrg(u, orgId));
        }
        applyFixed(p, body);
        if (p.getIdCard() != null) {
            personRepo.findByOrgIdAndIdCardAndDeleted(p.getOrgId(), p.getIdCard(), Boolean.FALSE)
                    .filter(x -> !x.getId().equals(p.getId()))
                    .ifPresent(x -> {
                        throw new BizException(BizException.CONFLICT,
                                "该单位已存在证件号 " + p.getIdCard() + " 的人员（" + x.getName() + "）");
                    });
        }
        p.setUpdatedAt(LocalDateTime.now());
        personRepo.save(p);
        saveExtras(id, body);
        logService.write(u.userId(), u.username(), "PERSON_UPDATE", "person",
                "编辑人员 #" + id + " " + nvl(p.getName()));
        return detail(id);
    }

    /** 删除人员（软删；同时清掉其状态记录，避免名册外残留行）。DEPT 只能删本单位。 */
    @Transactional
    public void delete(Long id) {
        AuthContext.CurrentUser u = AuthContext.require();
        assertPersonWrite(u);
        Person p = personRepo.findByIdAndDeleted(id, Boolean.FALSE)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "人员不存在：" + id));
        assertCanTouch(u, p);
        p.setDeleted(Boolean.TRUE);
        p.setDeletedAt(LocalDateTime.now());
        p.setUpdatedAt(p.getDeletedAt());
        personRepo.save(p);
        statusRepo.deleteByPersonId(id);
        logService.write(u.userId(), u.username(), "PERSON_DELETE", "person",
                "软删人员 #" + id + " " + nvl(p.getName()));
        log.info("软删人员 #{}「{}」", id, p.getName());
    }

    @Transactional(readOnly = true)
    public Map<String, Object> detail(Long id) {
        AuthContext.CurrentUser u = AuthContext.require();
        Person p = personRepo.findByIdAndDeleted(id, Boolean.FALSE)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "人员不存在：" + id));
        // §47.1：详情也不得暴露别单位人员
        Long scope = scopeService.readOrgId(u);
        if (scope != null && !scope.equals(p.getOrgId())) {
            throw new BizException(BizException.FORBIDDEN, "无权查看该人员");
        }
        return view(p, p.getSortNo() == null ? 1 : p.getSortNo(), orgNameMap(),
                extraRepo.findByPersonId(id),
                statusRepo.findFirstByPersonIdAndOrgIdOrderByFillTimeDescIdDesc(id, p.getOrgId()).orElse(null));
    }

    // ==================== 导出 / 导入 ====================

    /**
     * 导出 .xlsx：表头 = 序号 + 固定列 + 自定义列，文件名 {@code 人员信息-<单位>-<yyyyMMdd>.xlsx}。
     * 跨单位导出（中心/管理员且未指定 orgId）时在最前面补一列「单位」，使导出文件可原样导回。
     */
    @Transactional(readOnly = true)
    public ExportFile export(Long orgId, String keyword, List<String> columns) {
        AuthContext.CurrentUser u = AuthContext.require();
        Long scope = resolveReadOrg(u, orgId);
        String kw = keyword == null ? null : keyword.trim().toLowerCase();

        Map<Long, String> orgNames = orgNameMap();
        List<Person> rows = new ArrayList<>();
        for (Person p : personRepo.findByDeletedOrderBySortNoAscIdAsc(Boolean.FALSE)) {
            if (scope != null && !scope.equals(p.getOrgId())) {
                continue;
            }
            if (kw != null && !kw.isEmpty() && !match(p, kw)) {
                continue;
            }
            rows.add(p);
        }
        List<PersonColumn> customs = columnRepo.findAllByOrderBySortNoAscIdAsc();
        Map<Long, List<PersonExtra>> extras = extrasByPerson(rows.stream().map(Person::getId).toList());
        Map<Long, PersonStatus> latestStatus = latestStatusByPerson(rows.stream().map(Person::getId).toList());
        boolean multiOrg = scope == null;

        String unitName = scope == null ? "全部" : orgNames.getOrDefault(scope, "未知单位");
        String fileName = "人员信息-" + unitName + "-"
                + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd")) + ".xlsx";

        try (XSSFWorkbook wb = new XSSFWorkbook();
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("人员信息");
            Styles st = new Styles(wb);
            // 列计划（§47.3）：传了 columns 就按该顺序只导这些列；不传则沿用默认口径。
            List<String> plan = new ArrayList<>();
            List<String> heads = new ArrayList<>();
            if (columns == null || columns.isEmpty()) {
                if (multiOrg) {
                    addCol(plan, heads, ORG_KEY, ORG_LABEL);
                }
                addCol(plan, heads, SEQ_KEY, SEQ_LABEL);
                for (FixedColumn c : FIXED_COLUMNS) {
                    addCol(plan, heads, c.key(), c.label());
                }
                for (PersonColumn c : customs) {
                    addCol(plan, heads, c.getColKey(), c.getColLabel());
                }
                // §39：末尾追加只读的「当前状态」列（导入时忽略它）
                addCol(plan, heads, STATUS_KEY, STATUS_LABEL);
            } else {
                Map<String, String> customLabels = new HashMap<>();
                for (PersonColumn c : customs) {
                    customLabels.put(c.getColKey(), c.getColLabel());
                }
                for (String raw : columns) {
                    if (raw == null) {
                        continue;
                    }
                    String k = raw.trim();
                    if (k.isEmpty() || plan.contains(k)) {
                        continue;
                    }
                    if (SEQ_KEY.equals(k)) {
                        addCol(plan, heads, SEQ_KEY, SEQ_LABEL);
                    } else if (ORG_KEY.equals(k)) {
                        addCol(plan, heads, ORG_KEY, ORG_LABEL);
                    } else if (STATUS_KEY.equals(k)) {
                        addCol(plan, heads, STATUS_KEY, STATUS_LABEL);
                    } else if (FIXED_KEYS.contains(k)) {
                        addCol(plan, heads, k, fixedLabel(k));
                    } else if (customLabels.containsKey(k)) {
                        addCol(plan, heads, k, customLabels.get(k));
                    }
                    // 未知 key 静默忽略（§47.3）
                }
                if (plan.isEmpty()) {
                    throw new BizException(BizException.BAD_REQUEST, "columns 里没有可导出的列");
                }
            }
            Row head = sheet.createRow(0);
            for (int i = 0; i < heads.size(); i++) {
                Cell cell = head.createCell(i);
                cell.setCellValue(heads.get(i));
                cell.setCellStyle(st.head);
                sheet.setColumnWidth(i, widthOf(plan.get(i)));
            }
            int rowIdx = 1;
            int seq = 1;
            for (Person p : rows) {
                Row row = sheet.createRow(rowIdx++);
                Map<String, String> mine = extraMap(extras.getOrDefault(p.getId(), List.of()));
                Map<String, String> fixedVals = fixedValueMap(p);
                PersonStatus stt = latestStatus.get(p.getId());
                String statusText = stt == null ? ""
                        : (categoryText(stt.getCategory()) + "·" + typeText(stt.getTypeCode()));
                int col = 0;
                for (String key : plan) {
                    String v;
                    if (SEQ_KEY.equals(key)) {
                        v = String.valueOf(seq);
                    } else if (ORG_KEY.equals(key)) {
                        v = orgNames.getOrDefault(p.getOrgId(), "");
                    } else if (STATUS_KEY.equals(key)) {
                        v = statusText;
                    } else if (FIXED_KEYS.contains(key)) {
                        v = nvl(fixedVals.get(key));
                    } else {
                        v = nvl(mine.get(key));
                    }
                    Cell c = row.createCell(col++);
                    if (SEQ_KEY.equals(key)) {
                        c.setCellValue(Integer.parseInt(v));
                    } else {
                        c.setCellValue(v);
                    }
                    c.setCellStyle(st.plain);
                }
                seq++;
            }
            sheet.createFreezePane(1, 1);
            wb.write(bos);
            return new ExportFile(bos.toByteArray(), fileName);
        } catch (IOException e) {
            throw new BizException(BizException.SERVER_ERROR, "导出失败：" + e.getMessage());
        }
    }

    /**
     * 导入（xlsx / xls / csv）：按**列名**匹配表头（容忍列顺序变化），按 {@code id_card} upsert。
     * <ul>
     *   <li>证件号为空的行 → 计入 {@code skipped}，不报错</li>
     *   <li>已存在的（单位+证件号）→ 更新，{{@code updated}} +1；否则新增</li>
     *   <li>空白单元格不覆盖既有值（导出里为空的列不会把已有数据抹掉）</li>
     *   <li>目标单位：优先用行内「单位」列（跨单位导出文件原样导回），否则用 {@code orgId} 参数 / 当前账号归属</li>
     * </ul>
     */
    @Transactional
    public Map<String, Object> importFile(MultipartFile file, Long orgId) {
        AuthContext.CurrentUser u = AuthContext.require();
        assertPersonWrite(u);
        if (file == null || file.isEmpty()) {
            throw new BizException(BizException.BAD_REQUEST, "请选择要导入的 xlsx 或 csv 文件");
        }
        Long defaultOrg = targetOrg(u, orgId);
        Map<String, Long> orgByName = new HashMap<>();
        for (Org o : orgRepo.findAll()) {
            if (o.getName() != null) {
                orgByName.put(o.getName().trim(), o.getId());
            }
        }
        List<PersonColumn> customs = columnRepo.findAllByOrderBySortNoAscIdAsc();
        Map<String, String> customByLabel = new LinkedHashMap<>();
        for (PersonColumn c : customs) {
            customByLabel.put(c.getColLabel().trim(), c.getColKey());
        }

        int inserted = 0;
        int updated = 0;
        int skipped = 0;
        int unchanged = 0;
        List<Map<String, Object>> errors = new ArrayList<>();
        // 本次导入内已处理过的 (单位#证件号) → 人员，文件内重复行只更新不再插一条
        Map<String, Person> touched = new HashMap<>();
        int sortNo = personRepo.maxSortNoAll();

        List<String> headers;
        List<ImportRow> rows;
        try {
            SheetData data = readSheet(file);
            headers = data.headers();
            rows = data.rows();
        } catch (IOException e) {
            throw new BizException(BizException.BAD_REQUEST, "文件读取失败：" + e.getMessage());
        }

        try {
            for (ImportRow row : rows) {
                int rowNo = row.rowNo();
                List<String> cells = row.cells();
                if (cells.stream().allMatch(v -> v == null || v.isBlank())) {
                    continue;
                }
                Map<String, String> byLabel = new LinkedHashMap<>();
                for (int i = 0; i < cells.size() && i < headers.size(); i++) {
                    String key = headers.get(i);
                    if (key != null) {
                        byLabel.put(key, cells.get(i));
                    }
                }
                String idCard = null;
                for (Map.Entry<String, String> e : byLabel.entrySet()) {
                    if (ID_CARD_HEADERS.contains(e.getKey())) {
                        idCard = trimTo(e.getValue(), MAX_ID_CARD);
                        break;
                    }
                }
                if (idCard == null || idCard.isBlank()) {
                    skipped++;
                    continue;
                }
                Long rowOrg = defaultOrg;
                String orgCell = byLabel.get(ORG_LABEL);
                if (orgCell != null && !orgCell.isBlank()) {
                    Long found = orgByName.get(orgCell.trim());
                    if (found == null) {
                        addError(errors, rowNo, "单位不存在：" + orgCell.trim());
                        skipped++;
                        continue;
                    }
                    rowOrg = found;
                }
                // §47.1：非中心级只能维护本单位 —— 行内「单位」列若指向别单位，**整行跳过并报错**。
                // （不能静默改成自己单位：那会把中心导出的文件里别单位的行塞进本单位，还可能撞出重复证件号）
                if (!u.isHq()) {
                    if (!defaultOrg.equals(rowOrg)) {
                        addError(errors, rowNo, "不是本单位人员（该行单位：" + nvl(orgCell) + "），已跳过");
                        skipped++;
                        continue;
                    }
                    rowOrg = defaultOrg;
                }
                String key = rowOrg + "#" + idCard;
                Person p = touched.get(key);
                if (p == null) {
                    p = personRepo.findByOrgIdAndIdCardAndDeleted(rowOrg, idCard, Boolean.FALSE)
                            .orElse(null);
                }
                boolean isNew = p == null;
                if (isNew) {
                    p = new Person();
                    p.setOrgId(rowOrg);
                    p.setIdCard(idCard);
                    p.setSortNo(++sortNo);
                    p.setDeleted(Boolean.FALSE);
                    p.setCreatedAt(LocalDateTime.now());
                    applyImportRow(p, byLabel, true);
                    p.setUpdatedAt(LocalDateTime.now());
                    try {
                        personRepo.save(p);
                    } catch (RuntimeException e) {
                        addError(errors, rowNo, "写入失败：" + e.getMessage());
                        skipped++;
                        continue;
                    }
                    saveImportedExtras(p.getId(), byLabel, customByLabel);
                    touched.put(key, p);
                    inserted++;
                    continue;
                }
                // 已有人员：改动前后取指纹（固定列 + 自定义列），一字未变就不算 updated
                String beforeFp = fingerprint(p);
                applyImportRow(p, byLabel, false);
                saveImportedExtras(p.getId(), byLabel, customByLabel);
                if (beforeFp.equals(fingerprint(p))) {
                    unchanged++;
                    touched.put(key, p);
                    continue;
                }
                p.setUpdatedAt(LocalDateTime.now());
                try {
                    personRepo.save(p);
                } catch (RuntimeException e) {
                    addError(errors, rowNo, "写入失败：" + e.getMessage());
                    skipped++;
                    continue;
                }
                touched.put(key, p);
                updated++;
            }
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(BizException.BAD_REQUEST, "导入失败：" + e.getMessage());
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("inserted", inserted);
        out.put("updated", updated);
        out.put("skipped", skipped);
        out.put("unchanged", unchanged);
        out.put("errors", errors);
        logService.write(u.userId(), u.username(), "PERSON_IMPORT", "person",
                "导入人员：新增 " + inserted + "、更新 " + updated + "、跳过 " + skipped);
        log.info("人员导入完成：inserted={} updated={} unchanged={} skipped={} errors={}",
                inserted, updated, unchanged, skipped, errors.size());
        return out;
    }

    /** 导入读表结果：表头（列 index → 列名，空列名记 null）+ 数据行（带 Excel 行号）。 */
    private record SheetData(List<String> headers, List<ImportRow> rows) {
    }

    /** 一行数据：{@code rowNo} 是 Excel 里的 1-based 行号，错误明细按它指位。 */
    private record ImportRow(int rowNo, List<String> cells) {
    }

    /**
     * 读成「表头 + 数据行」：xlsx/xls 走 POI，csv 手写（双引号转义，UTF-8 优先、GBK 兜底）。
     * 表头按**列名**匹配，列顺序可以任意调换。
     */
    private SheetData readSheet(MultipartFile file) throws IOException {
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase();
        if (name.endsWith(".csv") || name.endsWith(".txt")) {
            return readCsv(file.getInputStream());
        }
        try (InputStream in = file.getInputStream(); Workbook wb = WorkbookFactory.create(in)) {
            Sheet sheet = wb.getSheetAt(0);
            DataFormatter fmt = new DataFormatter();
            int headIdx = sheet.getFirstRowNum();
            Row head = sheet.getRow(headIdx);
            if (head == null) {
                throw new BizException(BizException.BAD_REQUEST, "文件为空，没有可导入的行");
            }
            List<String> headers = new ArrayList<>();
            for (int i = 0; i < head.getLastCellNum(); i++) {
                Cell c = head.getCell(i);
                String v = c == null ? null : fmt.formatCellValue(c);
                headers.add(v == null || v.isBlank() ? null : v.trim());
            }
            List<ImportRow> rows = new ArrayList<>();
            for (int r = headIdx + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                List<String> cells = new ArrayList<>();
                for (int i = 0; i < headers.size(); i++) {
                    Cell c = row == null ? null : row.getCell(i);
                    cells.add(c == null ? null : fmt.formatCellValue(c));
                }
                rows.add(new ImportRow(r + 1, cells));
            }
            return new SheetData(headers, rows);
        }
    }

    /** 极简 CSV 解析：支持双引号包裹与 "" 转义，UTF-8 优先、GBK 兜底；首行为表头。 */
    private SheetData readCsv(InputStream in) throws IOException {
        byte[] bytes = in.readAllBytes();
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (text.contains("\uFFFD")) {
            text = new String(bytes, Charset.forName("GBK"));
        }
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        List<List<String>> out = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (quoted) {
                if (ch == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cell.append(ch);
                }
                continue;
            }
            if (ch == '"') {
                quoted = true;
            } else if (ch == ',') {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (ch == '\r') {
                // 忽略，等 \n
            } else if (ch == '\n') {
                row.add(cell.toString());
                cell.setLength(0);
                out.add(row);
                row = new ArrayList<>();
            } else {
                cell.append(ch);
            }
        }
        if (cell.length() > 0 || !row.isEmpty()) {
            row.add(cell.toString());
            out.add(row);
        }
        if (out.isEmpty()) {
            throw new BizException(BizException.BAD_REQUEST, "文件为空，没有可导入的行");
        }
        List<String> head = out.get(0);
        List<String> headers = new ArrayList<>(head.size());
        for (String h : head) {
            headers.add(h == null || h.isBlank() ? null : h.trim());
        }
        List<ImportRow> rows = new ArrayList<>(Math.max(0, out.size() - 1));
        for (int r = 1; r < out.size(); r++) {
            rows.add(new ImportRow(r + 1, out.get(r)));
        }
        return new SheetData(headers, rows);
    }

    private void applyImportRow(Person p, Map<String, String> byLabel, boolean isNew) {
        String v = byLabel.get("姓名");
        if (notBlank(v)) {
            p.setName(trimTo(v, MAX_NAME));
        }
        v = byLabel.get("部职别");
        if (notBlank(v)) {
            p.setPosition(trimTo(v, MAX_POSITION));
        }
        v = byLabel.get("性别");
        if (notBlank(v)) {
            p.setGender(trimTo(v, MAX_SMALL));
        }
        v = byLabel.get("政治面貌");
        if (notBlank(v)) {
            p.setPolitics(trimTo(v, MAX_SMALL));
        }
        v = byLabel.get("籍贯");
        if (notBlank(v)) {
            p.setNativePlace(trimTo(v, MAX_LONG));
        }
        v = byLabel.get("民族");
        if (notBlank(v)) {
            p.setNation(trimTo(v, MAX_SMALL));
        }
        v = byLabel.get("出生年月");
        if (notBlank(v)) {
            p.setBirthMonth(trimTo(v, MAX_SMALL));
        }
        v = byLabel.get("入党(团)时间");
        if (!notBlank(v)) {
            v = byLabel.get("入党（团）时间");
        }
        if (notBlank(v)) {
            p.setPartyJoin(trimTo(v, MAX_SMALL));
        }
        v = byLabel.get("文化程度");
        if (notBlank(v)) {
            p.setEducation(trimTo(v, MAX_SMALL));
        }
        v = byLabel.get("军衔等级");
        if (notBlank(v)) {
            p.setRankGrade(trimTo(v, MAX_MID));
        }
        v = byLabel.get("职务层级");
        if (notBlank(v)) {
            p.setDutyLevel(trimTo(v, MAX_MID));
        }
        v = byLabel.get("待遇级别及时间");
        if (notBlank(v)) {
            p.setTreatment(trimTo(v, MAX_LONG));
        }
        v = byLabel.get("毕业院校");
        if (notBlank(v)) {
            p.setSchool(trimTo(v, MAX_LONG));
        }
        v = byLabel.get("备注");
        if (notBlank(v)) {
            p.setRemark(trimTo(v, MAX_REMARK));
        }
        applyImportPersonType(p, byLabel, isNew);
    }

    /**
     * 导入的人员类别（§42.4）：
     * <ul>
     *   <li>文件里有「人员类别」列且单元格非空 → 按值（中文/代码都认）</li>
     *   <li>有该列但单元格空白 → **不覆盖**既有值（与其它列一致）</li>
     *   <li>没有该列 → 按部职别推断；已有类别的不覆盖（保护手工设置）</li>
     * </ul>
     */
    private void applyImportPersonType(Person p, Map<String, String> byLabel, boolean isNew) {
        boolean hasColumn = false;
        String cell = null;
        for (String h : PERSON_TYPE_HEADERS) {
            if (byLabel.containsKey(h)) {
                hasColumn = true;
                cell = byLabel.get(h);
                break;
            }
        }
        if (hasColumn) {
            if (notBlank(cell)) {
                try {
                    p.setPersonType(PersonTypes.parse(cell));
                } catch (BizException e) {
                    log.warn("导入的人员类别无法识别，保留原值：{}", cell);
                }
            }
            return;
        }
        String inferred = PersonTypes.infer(p.getPosition());
        if (inferred == null) {
            return;
        }
        if (isNew || p.getPersonType() == null) {
            p.setPersonType(inferred);
        }
    }

    private void saveImportedExtras(Long personId, Map<String, String> byLabel,
                                    Map<String, String> customByLabel) {
        for (Map.Entry<String, String> e : customByLabel.entrySet()) {
            String v = byLabel.get(e.getKey());
            if (!notBlank(v)) {
                continue;
            }
            upsertExtra(personId, e.getValue(), trimTo(v, MAX_EXTRA_VALUE));
        }
    }

    private void addError(List<Map<String, Object>> errors, int row, String reason) {
        if (errors.size() >= MAX_IMPORT_ERRORS) {
            return;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("row", row);
        m.put("reason", reason);
        errors.add(m);
    }

    // ==================== 内部工具 ====================

    /** DEPT 越权统一文案（增补 v2 §47.1）。 */
    private static final String UNIT_CROSS_ORG = "只能维护本单位人员";

    /**
     * 人员写操作权限（增补 v2 §47.1）：ADMIN / HQ / DEPT 可写，访客 403。
     * DEPT 的单位收口在 {@link #targetOrg} 与 {@link #assertCanTouch} 里做。
     */
    private void assertPersonWrite(AuthContext.CurrentUser u) {
        if (u.isVisitor()) {
            throw new BizException(BizException.FORBIDDEN, AuthContext.GUEST_READONLY);
        }
        if (!u.isHq() && !u.isUnit()) {
            throw new BizException(BizException.FORBIDDEN, "无权维护人员信息");
        }
    }

    /** 列定义写权限：仅中心/管理员（列定义全局共享，没有「本单位可用的列」这个概念）。 */
    private void assertColumnWrite(AuthContext.CurrentUser u) {
        if (u.isVisitor()) {
            throw new BizException(BizException.FORBIDDEN, AuthContext.GUEST_READONLY);
        }
        if (!u.isHq()) {
            throw new BizException(BizException.FORBIDDEN, "仅中心/管理员可维护列定义，部门/技术组只读");
        }
    }

    /** DEPT 只能改/删本单位人员（增补 v2 §47.1）；中心/管理员不限。 */
    private void assertCanTouch(AuthContext.CurrentUser u, Person p) {
        if (u.isHq()) {
            return;
        }
        if (!java.util.Objects.equals(u.orgId(), p.getOrgId())) {
            throw new BizException(BizException.FORBIDDEN, UNIT_CROSS_ORG);
        }
    }

    /** 读范围：中心级可视全部（可选按 orgId 收窄）；部门/技术组只能看本单位（入参被忽略）。 */
    private Long resolveReadOrg(AuthContext.CurrentUser u, Long requestedOrgId) {
        Long scope = scopeService.readOrgId(u);
        if (scope == null) {
            return requestedOrgId;
        }
        return scope;
    }

    /**
     * 写目标单位：中心级可指定任意已存在的单位；DEPT 一律收口到本单位 ——
     * 不传 orgId 时默认本单位；显式传了别单位则 403（增补 v2 §47.1）。
     */
    private Long targetOrg(AuthContext.CurrentUser u, Long requestedOrgId) {
        Long orgId = requestedOrgId;
        if (!u.isHq()) {
            Long own = u.orgId();
            if (orgId != null && !orgId.equals(own)) {
                throw new BizException(BizException.FORBIDDEN, UNIT_CROSS_ORG);
            }
            orgId = own;
        }
        if (orgId == null) {
            orgId = u.orgId();
        }
        if (orgId == null) {
            throw new BizException(BizException.BAD_REQUEST, "请指定归属单位 orgId");
        }
        if (orgRepo.findById(orgId).isEmpty()) {
            throw new BizException(BizException.BAD_REQUEST, "单位不存在：" + orgId);
        }
        return orgId;
    }

    private boolean match(Person p, String kw) {
        for (String v : new String[]{p.getName(), p.getIdCard(), p.getPosition(), p.getRemark()}) {
            if (v != null && v.toLowerCase().contains(kw)) {
                return true;
            }
        }
        return false;
    }

    private void applyFixed(Person p, Map<String, Object> body) {
        String v = trim(Json.str(body, "idCard", "id_card", "证件号"), MAX_ID_CARD);
        if (v != null) {
            p.setIdCard(v);
        }
        v = trim(Json.str(body, "name", "姓名"), MAX_NAME);
        if (v != null) {
            p.setName(v);
        }
        v = trim(Json.str(body, "position", "duty", "部职别"), MAX_POSITION);
        if (v != null) {
            p.setPosition(v);
        }
        // §42：手工传了值就以传入值为准（不覆盖成推断值）；传空 = 显式改成未分类
        if (hasPersonTypeKey(body)) {
            p.setPersonType(PersonTypes.parse(Json.str(body, "personType", "person_type", "人员类别")));
        }
        v = trim(Json.str(body, "gender", "性别"), MAX_SMALL);
        if (v != null) {
            p.setGender(v);
        }
        v = trim(Json.str(body, "politics", "政治面貌"), MAX_SMALL);
        if (v != null) {
            p.setPolitics(v);
        }
        v = trim(Json.str(body, "nativePlace", "native_place", "籍贯"), MAX_LONG);
        if (v != null) {
            p.setNativePlace(v);
        }
        v = trim(Json.str(body, "nation", "民族"), MAX_SMALL);
        if (v != null) {
            p.setNation(v);
        }
        v = trim(Json.str(body, "birthMonth", "birth_month", "出生年月"), MAX_SMALL);
        if (v != null) {
            p.setBirthMonth(v);
        }
        v = trim(Json.str(body, "partyJoin", "party_join", "入党时间"), MAX_SMALL);
        if (v != null) {
            p.setPartyJoin(v);
        }
        v = trim(Json.str(body, "education", "文化程度"), MAX_SMALL);
        if (v != null) {
            p.setEducation(v);
        }
        v = trim(Json.str(body, "rankGrade", "rank_grade", "军衔等级"), MAX_MID);
        if (v != null) {
            p.setRankGrade(v);
        }
        v = trim(Json.str(body, "dutyLevel", "duty_level", "职务层级"), MAX_MID);
        if (v != null) {
            p.setDutyLevel(v);
        }
        v = trim(Json.str(body, "treatment", "待遇级别及时间"), MAX_LONG);
        if (v != null) {
            p.setTreatment(v);
        }
        v = trim(Json.str(body, "school", "毕业院校"), MAX_LONG);
        if (v != null) {
            p.setSchool(v);
        }
        v = trim(Json.str(body, "remark", "备注"), MAX_REMARK);
        if (v != null) {
            p.setRemark(v);
        }
    }

    /** 自定义列值：body.extras = {colKey: value}（也接受 extras 为对象外的平铺键）。 */
    private void saveExtras(Long personId, Map<String, Object> body) {
        Object raw = Json.raw(body, "extras", "extra");
        if (!(raw instanceof Map<?, ?> map)) {
            return;
        }
        for (Map.Entry<?, ?> e : map.entrySet()) {
            String key = String.valueOf(e.getKey());
            String v = e.getValue() == null ? null : trimTo(String.valueOf(e.getValue()), MAX_EXTRA_VALUE);
            if (v == null) {
                extraRepo.findByPersonIdAndColKey(personId, key).ifPresent(extraRepo::delete);
                continue;
            }
            upsertExtra(personId, key, v);
        }
    }

    /**
     * 导入用「指纹」：固定列 + 自定义列值的完整快照。
     * 导入前后指纹相同 → 这一行没有任何改动，不计入 {@code updated}，也不动 {@code updated_at}。
     */
    private String fingerprint(Person p) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.join("\u0001", fixedValues(p)));
        List<String> extras = new ArrayList<>();
        for (PersonExtra e : extraRepo.findByPersonId(p.getId())) {
            extras.add(e.getColKey() + "=" + nvl(e.getColValue()));
        }
        java.util.Collections.sort(extras);
        for (String s : extras) {
            sb.append('\u0002').append(s);
        }
        return sb.toString();
    }

    private void upsertExtra(Long personId, String colKey, String value) {        PersonExtra ex = extraRepo.findByPersonIdAndColKey(personId, colKey).orElse(null);
        if (ex == null) {
            ex = new PersonExtra();
            ex.setPersonId(personId);
            ex.setColKey(colKey);
        }
        ex.setColValue(value);
        extraRepo.save(ex);
    }

    private Map<Long, List<PersonExtra>> extrasByPerson(List<Long> personIds) {
        Map<Long, List<PersonExtra>> out = new HashMap<>();
        if (personIds == null || personIds.isEmpty()) {
            return out;
        }
        for (PersonExtra e : extraRepo.findByPersonIdIn(personIds)) {
            out.computeIfAbsent(e.getPersonId(), k -> new ArrayList<>()).add(e);
        }
        return out;
    }

    private static Map<String, String> extraMap(List<PersonExtra> rows) {
        Map<String, String> m = new LinkedHashMap<>();
        for (PersonExtra e : rows) {
            m.put(e.getColKey(), e.getColValue());
        }
        return m;
    }

    /**
     * §39：批量取每个人员的最新一条在位状态（按 fill_time 倒序取首条）；§41.2 未审核记录按可见性过滤。
     * §44.4：只取 {@code backed=0}（未归队）的最新一条——已归队确认的记录不再作为「当前状态」，
     * 该人因此回到「在位、无在外记录」（前端显示 —）。
     */
    private Map<Long, PersonStatus> latestStatusByPerson(List<Long> personIds) {
        Map<Long, PersonStatus> out = new LinkedHashMap<>();
        if (personIds == null || personIds.isEmpty()) {
            return out;
        }
        for (PersonStatus st : statusRepo.findByPersonIdInOrderByFillTimeDescIdDesc(personIds)) {
            if (out.containsKey(st.getPersonId()) || st.isBacked()
                    || !statusService.visibleToCurrent(st)) {
                continue;
            }
            out.put(st.getPersonId(), st);
        }
        return out;
    }

    /** §39：把在位状态压成前端要用的结构；无记录返回 null。 */
    private Map<String, Object> statusView(PersonStatus st) {
        if (st == null) {
            return null;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        String cat = st.getCategory();
        String type = st.getTypeCode();
        m.put("category", cat);
        m.put("categoryText", "IN_PLACE".equals(cat) ? "在位" : ("ABSENT".equals(cat) ? "不在位" : ""));
        m.put("typeCode", type);
        m.put("typeText", typeText(type));
        m.put("location", st.getLocation());
        m.put("reason", st.getReason());
        m.put("leaveTime", DateParser.format(st.getLeaveTime()));
        m.put("returnTime", DateParser.format(st.getReturnTime()));
        m.put("fillTime", DateParser.format(st.getFillTime()));
        m.put("phone", st.getPhone());
        m.put("manager", st.getManager());
        m.put("remark", st.getRemark());
        m.put("rowColor", statusService.rowColorOf(st));
        return m;
    }

    /** 分类中文。 */
    private String categoryText(String cat) {
        if ("IN_PLACE".equals(cat)) {
            return "在位";
        }
        return "ABSENT".equals(cat) ? "不在位" : "";
    }

    /** 类型中文（与 PersonStatusService 保持一致）。 */
    private String typeText(String type) {
        if (type == null) {
            return "";
        }
        return switch (type) {
            case "TRIP" -> "出差";
            case "SECONDMENT" -> "借调";
            case "LEAVE" -> "探亲休假";
            case "TRAINING" -> "学习培训";
            case "HOSPITAL" -> "住院";
            default -> type;
        };
    }

    private Map<String, Object> view(Person p, int seq, Map<Long, String> orgNames,
                                     List<PersonExtra> extras, PersonStatus status) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId());
        m.put("seq", seq);
        m.put("orgId", p.getOrgId());
        m.put("orgName", orgNames.getOrDefault(p.getOrgId(), ""));
        m.put("idCard", p.getIdCard());
        m.put("name", p.getName());
        m.put("position", p.getPosition());
        m.put("personType", p.getPersonType());
        m.put("personTypeText", PersonTypes.text(p.getPersonType()));
        m.put("gender", p.getGender());
        m.put("politics", p.getPolitics());
        m.put("nativePlace", p.getNativePlace());
        m.put("nation", p.getNation());
        m.put("birthMonth", p.getBirthMonth());
        m.put("partyJoin", p.getPartyJoin());
        m.put("education", p.getEducation());
        m.put("rankGrade", p.getRankGrade());
        m.put("dutyLevel", p.getDutyLevel());
        m.put("treatment", p.getTreatment());
        m.put("school", p.getSchool());
        m.put("remark", p.getRemark());
        m.put("sortNo", p.getSortNo());
        m.put("extras", extraMap(extras));
        // §39：人员列表同步显示该人最新一条在位状态（只读，改动仍走人员在位状态模块）
        m.put("status", statusView(status));
        m.put("createdAt", DateParser.format(p.getCreatedAt()));
        m.put("updatedAt", DateParser.format(p.getUpdatedAt()));
        return m;
    }

    /** 导出列名 → 固定列 key 反查（§47.3 的 columns 参数用 key，表头用 label）。 */
    private static String fixedLabel(String key) {
        for (FixedColumn c : FIXED_COLUMNS) {
            if (c.key().equals(key)) {
                return c.label();
            }
        }
        return key;
    }

    /** 按 key 索引的固定列取值（§47.3 自定义列顺序导出时按 key 取值）。 */
    private static Map<String, String> fixedValueMap(Person p) {
        List<String> vals = fixedValues(p);
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < FIXED_COLUMNS.size() && i < vals.size(); i++) {
            m.put(FIXED_COLUMNS.get(i).key(), vals.get(i));
        }
        return m;
    }

    private static void addCol(List<String> plan, List<String> heads, String key, String label) {
        plan.add(key);
        heads.add(label);
    }

    private static int widthOf(String key) {
        if (SEQ_KEY.equals(key)) {
            return 2000;
        }
        if ("idCard".equals(key)) {
            return 6400;
        }
        return 4200;
    }

    /** 固定列取值（顺序与 {@link #FIXED_COLUMNS} 严格一致；人员类别导出中文，未分类写空）。 */
    private static List<String> fixedValues(Person p) {
        return List.of(
                nvl(p.getIdCard()), nvl(p.getName()), nvl(p.getPosition()),
                PersonTypes.excelText(p.getPersonType()), nvl(p.getGender()),
                nvl(p.getPolitics()), nvl(p.getNativePlace()), nvl(p.getNation()),
                nvl(p.getBirthMonth()), nvl(p.getPartyJoin()), nvl(p.getEducation()),
                nvl(p.getRankGrade()), nvl(p.getDutyLevel()), nvl(p.getTreatment()),
                nvl(p.getSchool()), nvl(p.getRemark()));
    }

    private Map<Long, String> orgNameMap() {
        Map<Long, String> m = new LinkedHashMap<>();
        for (Org o : orgRepo.findAllByOrderBySortNoAscIdAsc()) {
            m.put(o.getId(), o.getName());
        }
        return m;
    }

    private static boolean notBlank(String v) {
        return v != null && !v.isBlank();
    }

    /**
     * 请求体里是否**显式提到了**人员类别（哪怕值是 null/空串）。
     * 「没提到」才允许自动推断；「提到但为空」是手工改成未分类。
     */
    private static boolean hasPersonTypeKey(Map<String, Object> body) {
        if (body == null) {
            return false;
        }
        return body.containsKey("personType") || body.containsKey("person_type")
                || body.containsKey("人员类别");
    }

    private static String nvl(String v) {
        return v == null ? "" : v;
    }

    private static boolean parseBool(Object v) {
        if (v instanceof Boolean b) {
            return b;
        }
        String s = String.valueOf(v).trim().toLowerCase();
        return !("false".equals(s) || "0".equals(s) || "no".equals(s));
    }

    private static String trim(String v, int max) {
        if (v == null) {
            return null;
        }
        String s = v.trim();
        if (s.isEmpty()) {
            return null;
        }
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static String trimTo(String v, int max) {
        if (v == null) {
            return null;
        }
        String s = v.trim();
        if (s.isEmpty()) {
            return null;
        }
        return s.length() > max ? s.substring(0, max) : s;
    }

    /** 导出用的最小样式集。 */
    private static final class Styles {
        final CellStyle head;
        final CellStyle plain;

        Styles(Workbook wb) {
            Font hf = wb.createFont();
            hf.setBold(true);
            hf.setFontHeightInPoints((short) 11);
            head = wb.createCellStyle();
            head.setFont(hf);
            head.setAlignment(HorizontalAlignment.CENTER);
            head.setVerticalAlignment(VerticalAlignment.CENTER);
            head.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            head.setBorderBottom(BorderStyle.THIN);
            head.setWrapText(true);

            plain = wb.createCellStyle();
            plain.setVerticalAlignment(VerticalAlignment.CENTER);
            plain.setBorderBottom(BorderStyle.HAIR);
            plain.setWrapText(false);
        }
    }

    /** 供控制器声明 MIME。 */
    public static String xlsxMime() {
        return XLSX_MIME;
    }
}
