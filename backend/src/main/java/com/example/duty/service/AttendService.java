package com.example.duty.service;

import com.example.duty.common.AuthContext;
import com.example.duty.common.BizException;
import com.example.duty.common.Json;
import com.example.duty.entity.AttendPerson;
import com.example.duty.entity.AttendRecord;
import com.example.duty.entity.Org;
import com.example.duty.repo.AttendPersonRepository;
import com.example.duty.repo.AttendRecordRepository;
import com.example.duty.repo.OrgRepository;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 参会任务统计表（增补 v2 §26，技术组专属）。
 *
 * <p><b>权限</b>：仅 {@code role=DEPT} 且组织名含「技术组」可用；admin / HQ / 一部 / 二部 一律 403。
 * 数据按 <b>组织</b> 隔离（{@code org_id}=技术组），同单位多账号共享同一张表。
 *
 * <p><b>dates</b>：由 {@code minDate} 到 {@code maxDate} 逐日连续（含无记录的中间日），无数据时为空数组。
 * <b>跨天</b>：首日格写 content，其余写「（续）」并保持同色（导出与界面一致）。
 */
@Service
public class AttendService {

    private static final String TECH_ROOM = "技术组";
    private static final String CONTINUED = "（续）";
    private static final int MAX_CONTENT = 1000;
    /** 具体时间文本上限，与 {@code attend_record.time_text varchar(60)} 对齐 */
    private static final int MAX_TIME_TEXT = 60;

    private final AttendPersonRepository personRepo;
    private final AttendRecordRepository recordRepo;
    private final OrgRepository orgRepo;

    public AttendService(AttendPersonRepository personRepo, AttendRecordRepository recordRepo,
                         OrgRepository orgRepo) {
        this.personRepo = personRepo;
        this.recordRepo = recordRepo;
        this.orgRepo = orgRepo;
    }

    /** 导出的二进制流 + 建议文件名 */
    public record ExportFile(byte[] bytes, String fileName) {
    }

    private record Filters(String type, String keyword, boolean onlyWithRecords,
                           LocalDate from, LocalDate to) {
    }

    /** §31：清单里的日期文字，单日直接写日期，跨天写成「起~止」。 */
    private String dateRangeText(AttendRecord r) {
        LocalDate s = r.getStartDate();
        LocalDate e = r.getEndDate() == null ? s : r.getEndDate();
        return s.equals(e) ? s.toString() : s + "~" + e;
    }

    /** §31：清单里的工作内容，带类型前缀与具体时间（如「【会议】战备会（09:00-11:30）」）。 */
    private String listText(AttendRecord r) {
        String prefix = AttendRecord.TYPE_TASK.equals(r.getType()) ? "【任务】" : "【会议】";
        String time = (r.getTimeText() == null || r.getTimeText().isBlank())
                ? "" : "（" + r.getTimeText().trim() + "）";
        return prefix + r.getContent() + time;
    }

    private record View(List<AttendPerson> persons, List<LocalDate> dates, List<AttendRecord> records,
                        LocalDate minDate, LocalDate maxDate) {
    }

    // ==================== 权限 ====================

    /**
     * 技术组专属：必须 DEPT（增补 v2 §33.1 起也放行**技术组访客**）且组织名含「技术组」。
     * 不能用 {@code requireUnit()} 就完事——一部/二部也是 DEPT，必须再校验组织名。
     * 访客只能读：写接口由 {@code AuthInterceptor} 的访客只读闸门统一 403。
     */
    private AuthContext.CurrentUser requireTechRoom() {
        AuthContext.CurrentUser u = AuthContext.require();
        if (!u.isUnit() && !u.isVisitor()) {
            throw new BizException(BizException.FORBIDDEN, "参会任务统计表仅技术组可用");
        }
        if (u.orgId() == null) {
            throw new BizException(BizException.FORBIDDEN, "当前账号未绑定单位，无法使用参会任务统计表");
        }
        Org org = orgRepo.findById(u.orgId()).orElse(null);
        String name = org == null ? null : org.getName();
        if (name == null || !name.contains(TECH_ROOM)) {
            throw new BizException(BizException.FORBIDDEN, "参会任务统计表仅技术组可用");
        }
        return u;
    }

    // ==================== 人员名单 ====================

    /** GET /api/attend/persons */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> listPersons() {
        AuthContext.CurrentUser u = requireTechRoom();
        List<Map<String, Object>> out = new ArrayList<>();
        for (AttendPerson p : personRepo.findByOrgIdAndDeletedOrderBySortNoAscIdAsc(u.orgId(), 0)) {
            out.add(personView(p));
        }
        return out;
    }

    /** POST /api/attend/persons：同名（org 内）→ 409 */
    @Transactional
    public Map<String, Object> addPerson(Map<String, Object> body) {
        AuthContext.CurrentUser u = requireTechRoom();
        String name = trim(Json.str(body, "name"));
        if (name == null) {
            throw new BizException(BizException.BAD_REQUEST, "请填写人员姓名");
        }
        if (name.length() > 100) {
            throw new BizException(BizException.BAD_REQUEST, "人员姓名不能超过 100 字");
        }
        if (personRepo.findFirstByOrgIdAndNameAndDeleted(u.orgId(), name, 0).isPresent()) {
            throw new BizException(BizException.CONFLICT, "人员「" + name + "」已存在");
        }
        AttendPerson p = new AttendPerson();
        p.setOrgId(u.orgId());
        p.setName(name);
        Integer max = personRepo.maxSortNo(u.orgId());
        p.setSortNo((max == null ? 0 : max) + 1);
        p.setDeleted(0);
        p.setCreatedAt(LocalDateTime.now());
        return personView(personRepo.save(p));
    }

    /** DELETE /api/attend/persons/{id}：软删，历史记录的 person_name 冗余不受影响 */
    @Transactional
    public Map<String, Object> deletePerson(Long id) {
        AuthContext.CurrentUser u = requireTechRoom();
        AttendPerson p = personRepo.findByIdAndOrgIdAndDeleted(id, u.orgId(), 0)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "人员不存在或已删除"));
        p.setDeleted(1);
        personRepo.save(p);
        return Map.of("id", id, "deleted", true);
    }

    // ==================== 记录 ====================

    /** GET /api/attend/records */
    @Transactional(readOnly = true)
    public Map<String, Object> query(String type, String keyword, String onlyWithRecords,
                                     String from, String to) {
        return toJson(buildView(parseFilters(type, keyword, onlyWithRecords, from, to)));
    }

    /** POST /api/attend/records */
    @Transactional
    public Map<String, Object> createRecord(Map<String, Object> body) {
        AuthContext.CurrentUser u = requireTechRoom();
        Long personId = Json.lng(body, "personId", "person_id");
        if (personId == null) {
            throw new BizException(BizException.BAD_REQUEST, "请选择人员");
        }
        AttendPerson p = mustGetPerson(personId, u.orgId());
        LocalDate start = parseDate(Json.str(body, "startDate", "start_date"), "开始日期", true);
        LocalDate end = parseDate(Json.str(body, "endDate", "end_date"), "结束日期", false);
        if (end == null) {
            end = start;
        }
        checkRange(start, end);
        String type = parseType(Json.str(body, "type"));
        String content = requireContent(Json.str(body, "content"));
        String timeText = clipTimeText(Json.str(body, "timeText", "time_text"));

        AttendRecord r = new AttendRecord();
        r.setOrgId(u.orgId());
        r.setPersonId(p.getId());
        r.setPersonName(p.getName());
        r.setStartDate(start);
        r.setEndDate(end);
        r.setType(type);
        r.setContent(content);
        r.setTimeText(timeText);
        LocalDateTime now = LocalDateTime.now();
        r.setCreatedAt(now);
        r.setUpdatedAt(now);
        return recordView(recordRepo.save(r));
    }

    /** PUT /api/attend/records/{id}：未传的字段保持原值 */
    @Transactional
    public Map<String, Object> updateRecord(Long id, Map<String, Object> body) {
        AuthContext.CurrentUser u = requireTechRoom();
        AttendRecord r = recordRepo.findByIdAndOrgId(id, u.orgId())
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "记录不存在"));

        Long personId = Json.lng(body, "personId", "person_id");
        if (personId != null) {
            AttendPerson p = mustGetPerson(personId, u.orgId());
            r.setPersonId(p.getId());
            r.setPersonName(p.getName());
        }
        LocalDate start = parseDate(Json.str(body, "startDate", "start_date"), "开始日期", false);
        if (start != null) {
            r.setStartDate(start);
        }
        LocalDate end = parseDate(Json.str(body, "endDate", "end_date"), "结束日期", false);
        if (end != null) {
            r.setEndDate(end);
        }
        checkRange(r.getStartDate(), r.getEndDate());
        String type = Json.str(body, "type");
        if (type != null && !type.isBlank()) {
            r.setType(parseType(type));
        }
        String content = Json.str(body, "content");
        if (content != null) {
            r.setContent(requireContent(content));
        }
        // §27.2.6：传了就改（传空串即清空），不传保持原值
        if (body.containsKey("timeText") || body.containsKey("time_text")) {
            r.setTimeText(clipTimeText(Json.str(body, "timeText", "time_text")));
        }
        r.setUpdatedAt(LocalDateTime.now());
        return recordView(recordRepo.save(r));
    }

    /** DELETE /api/attend/records/{id}：本表不需要回收站，硬删 */
    @Transactional
    public Map<String, Object> deleteRecord(Long id) {
        AuthContext.CurrentUser u = requireTechRoom();
        AttendRecord r = recordRepo.findByIdAndOrgId(id, u.orgId())
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "记录不存在"));
        recordRepo.delete(r);
        return Map.of("id", id, "deleted", true);
    }

    // ==================== 导出 ====================

    /** GET /api/attend/export → .xlsx 矩阵，遵循与 GET records 相同的筛选条件 */
    @Transactional(readOnly = true)
    public ExportFile export(String type, String keyword, String onlyWithRecords,
                             String from, String to) {
        View v = buildView(parseFilters(type, keyword, onlyWithRecords, from, to));
        LocalDate lo = v.minDate() == null ? LocalDate.now() : v.minDate();
        LocalDate hi = v.maxDate() == null ? LocalDate.now() : v.maxDate();
        String fileName = "参会任务统计表-" + lo + "-" + hi + ".xlsx";

        try (XSSFWorkbook wb = new XSSFWorkbook();
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("参会任务统计表");
            Styles st = new Styles(wb);

            // §31：导出改成人员清单（姓名 / 日期 / 工作内容），不再输出日期矩阵，
            // 因为用户只需要「所有人的姓名 + 所做工作 + 日期」，日历式表格对他的用途太重。
            Row head = sheet.createRow(0);
            String[] heads = {"姓名", "日期", "工作内容"};
            for (int i = 0; i < heads.length; i++) {
                Cell c = head.createCell(i);
                c.setCellValue(heads[i]);
                c.setCellStyle(st.head);
            }
            sheet.setColumnWidth(0, 3600);
            sheet.setColumnWidth(1, 5400);
            sheet.setColumnWidth(2, 16000);

            Map<Long, List<AttendRecord>> byPerson = new HashMap<>();
            for (AttendRecord r : v.records()) {
                byPerson.computeIfAbsent(r.getPersonId(), k -> new ArrayList<>()).add(r);
            }
            byPerson.values().forEach(list -> list.sort(
                    Comparator.comparing(AttendRecord::getStartDate)
                            .thenComparing(r -> r.getEndDate() == null ? r.getStartDate() : r.getEndDate())));

            int rowIdx = 1;
            for (AttendPerson p : v.persons()) {
                List<AttendRecord> mine = byPerson.getOrDefault(p.getId(), List.of());
                if (mine.isEmpty()) {
                    // 名单里的人都出现，"没有工作"也留一行，姓名不丢
                    Row row = sheet.createRow(rowIdx++);
                    row.setHeight((short) 400);
                    Cell nc = row.createCell(0);
                    nc.setCellValue(p.getName());
                    nc.setCellStyle(st.name);
                    row.createCell(1).setCellStyle(st.plain);
                    row.createCell(2).setCellStyle(st.plain);
                    continue;
                }
                for (AttendRecord r : mine) {
                    Row row = sheet.createRow(rowIdx++);
                    row.setHeight((short) 400);
                    Cell nc = row.createCell(0);
                    nc.setCellValue(p.getName());
                    nc.setCellStyle(st.name);
                    Cell dc = row.createCell(1);
                    dc.setCellValue(dateRangeText(r));
                    dc.setCellStyle(st.plain);
                    Cell cc = row.createCell(2);
                    cc.setCellValue(listText(r));
                    cc.setCellStyle(AttendRecord.TYPE_TASK.equals(r.getType()) ? st.task : st.meeting);
                }
            }
            sheet.createFreezePane(0, 1);
            wb.write(bos);
            return new ExportFile(bos.toByteArray(), fileName);
        } catch (IOException e) {
            throw new BizException(BizException.SERVER_ERROR, "导出失败：" + e.getMessage());
        }
    }

    /** 该日期上覆盖的记录；多条时取开始日最早的一条（records 已按 start_date 升序）。 */
    private static AttendRecord covering(List<AttendRecord> mine, LocalDate d) {
        for (AttendRecord r : mine) {
            if (!d.isBefore(r.getStartDate()) && !d.isAfter(r.getEndDate())) {
                return r;
            }
        }
        return null;
    }

    /** 表头日期文案：11月10日 周一 */
    private static String dateLabel(LocalDate d) {
        return d.getMonthValue() + "月" + d.getDayOfMonth() + "日 " + weekLabel(d.getDayOfWeek());
    }

    private static String weekLabel(DayOfWeek w) {
        return switch (w) {
            case MONDAY -> "周一";
            case TUESDAY -> "周二";
            case WEDNESDAY -> "周三";
            case THURSDAY -> "周四";
            case FRIDAY -> "周五";
            case SATURDAY -> "周六";
            case SUNDAY -> "周日";
        };
    }

    /** 导出用的单元格样式集合 */
    private static final class Styles {
        final CellStyle head;
        final CellStyle name;
        final CellStyle plain;
        final CellStyle meeting;
        final CellStyle task;

        Styles(XSSFWorkbook wb) {
            this.head = base(wb, true, IndexedColors.GREY_25_PERCENT, null);
            this.name = base(wb, true, IndexedColors.WHITE, null);
            this.plain = base(wb, false, IndexedColors.WHITE, null);
            // 会议=蓝，任务=橙
            this.meeting = base(wb, false, IndexedColors.LIGHT_CORNFLOWER_BLUE, IndexedColors.DARK_BLUE);
            this.task = base(wb, false, IndexedColors.LIGHT_ORANGE, IndexedColors.ORANGE);
        }

        private static CellStyle base(XSSFWorkbook wb, boolean bold, IndexedColors fill,
                                     IndexedColors fontColor) {
            CellStyle cs = wb.createCellStyle();
            Font f = wb.createFont();
            f.setBold(bold);
            if (fontColor != null) {
                f.setColor(fontColor.getIndex());
            }
            cs.setFont(f);
            if (fill != null) {
                cs.setFillForegroundColor(fill.getIndex());
                cs.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            }
            cs.setAlignment(HorizontalAlignment.CENTER);
            cs.setVerticalAlignment(VerticalAlignment.CENTER);
            cs.setWrapText(true);
            cs.setBorderTop(BorderStyle.THIN);
            cs.setBorderBottom(BorderStyle.THIN);
            cs.setBorderLeft(BorderStyle.THIN);
            cs.setBorderRight(BorderStyle.THIN);
            return cs;
        }
    }

    // ==================== 内部：视图组装 ====================

    private View buildView(Filters f) {
        AuthContext.CurrentUser u = requireTechRoom();
        Long orgId = u.orgId();

        List<AttendPerson> persons = personRepo.findByOrgIdAndDeletedOrderBySortNoAscIdAsc(orgId, 0);
        Set<Long> activeIds = new HashSet<>();
        for (AttendPerson p : persons) {
            activeIds.add(p.getId());
        }

        List<AttendRecord> filtered = new ArrayList<>();
        for (AttendRecord r : recordRepo.findByOrgIdOrderByStartDateAscIdAsc(orgId)) {
            // 已软删人员的记录不进视图（人员名单即矩阵的行）
            if (r.getPersonId() == null || !activeIds.contains(r.getPersonId())) {
                continue;
            }
            if (f.type() != null && !f.type().equals(r.getType())) {
                continue;
            }
            if (f.keyword() != null && !matchesKeyword(r, f.keyword())) {
                continue;
            }
            if (f.from() != null && r.getEndDate().isBefore(f.from())) {
                continue;
            }
            if (f.to() != null && r.getStartDate().isAfter(f.to())) {
                continue;
            }
            filtered.add(r);
        }

        if (f.onlyWithRecords()) {
            Set<Long> withRecords = new HashSet<>();
            for (AttendRecord r : filtered) {
                withRecords.add(r.getPersonId());
            }
            List<AttendPerson> kept = new ArrayList<>();
            for (AttendPerson p : persons) {
                if (withRecords.contains(p.getId())) {
                    kept.add(p);
                }
            }
            persons = kept;
        }

        LocalDate lo = null;
        LocalDate hi = null;
        // §30.2：给了完整 from/to 就按该区间铺满每一天（即使范围内没记录也要出格子）；
        // 否则才退回「由记录决定跨度」，并允许单边裁剪。
        if (f.from() != null && f.to() != null) {
            lo = f.from();
            hi = f.to();
        } else {
            for (AttendRecord r : filtered) {
                if (lo == null || r.getStartDate().isBefore(lo)) {
                    lo = r.getStartDate();
                }
                if (hi == null || r.getEndDate().isAfter(hi)) {
                    hi = r.getEndDate();
                }
            }
            if (lo != null) {
                if (f.from() != null && f.from().isAfter(lo)) {
                    lo = f.from();
                }
                if (f.to() != null && f.to().isBefore(hi)) {
                    hi = f.to();
                }
            }
        }
        if (lo != null && hi != null && lo.isAfter(hi)) {
            lo = null;
            hi = null;
        }

        // §30.2：跨度上限 92 天，避免一次渲染几百列
        if (lo != null && hi != null && lo.plusDays(92).isBefore(hi)) {
            hi = lo.plusDays(92);
        }
        List<LocalDate> dates = new ArrayList<>();
        if (lo != null) {
            for (LocalDate d = lo; !d.isAfter(hi); d = d.plusDays(1)) {
                dates.add(d);
            }
        }
        return new View(persons, dates, filtered, lo, hi);
    }

    private Map<String, Object> toJson(View v) {
        List<Map<String, Object>> persons = new ArrayList<>();
        for (AttendPerson p : v.persons()) {
            persons.add(personView(p));
        }
        List<String> dates = new ArrayList<>();
        for (LocalDate d : v.dates()) {
            dates.add(d.toString());
        }
        List<Map<String, Object>> records = new ArrayList<>();
        for (AttendRecord r : v.records()) {
            records.add(recordView(r));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("persons", persons);
        m.put("dates", dates);
        m.put("records", records);
        m.put("minDate", v.minDate() == null ? null : v.minDate().toString());
        m.put("maxDate", v.maxDate() == null ? null : v.maxDate().toString());
        return m;
    }

    private static Map<String, Object> personView(AttendPerson p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId());
        m.put("name", p.getName());
        m.put("sortNo", p.getSortNo());
        return m;
    }

    private static Map<String, Object> recordView(AttendRecord r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("personId", r.getPersonId());
        m.put("personName", r.getPersonName());
        m.put("startDate", r.getStartDate() == null ? null : r.getStartDate().toString());
        m.put("endDate", r.getEndDate() == null ? null : r.getEndDate().toString());
        m.put("type", r.getType());
        m.put("content", r.getContent());
        m.put("timeText", r.getTimeText());
        return m;
    }

    // ==================== 内部：参数校验 ====================

    private Filters parseFilters(String type, String keyword, String onlyWithRecords,
                                 String from, String to) {
        String t = trim(type);
        if (t != null) {
            t = parseType(t);
        }
        String k = trim(keyword);
        boolean only = "true".equalsIgnoreCase(trim(onlyWithRecords))
                || "1".equals(trim(onlyWithRecords));
        LocalDate f = parseDate(from, "from", false);
        LocalDate t2 = parseDate(to, "to", false);
        if (f != null && t2 != null && t2.isBefore(f)) {
            throw new BizException(BizException.BAD_REQUEST, "结束日期不能早于开始日期");
        }
        return new Filters(t, k, only, f, t2);
    }

    private static boolean matchesKeyword(AttendRecord r, String keyword) {
        String k = keyword.toLowerCase(Locale.ROOT);
        String name = r.getPersonName() == null ? "" : r.getPersonName().toLowerCase(Locale.ROOT);
        String content = r.getContent() == null ? "" : r.getContent().toLowerCase(Locale.ROOT);
        return name.contains(k) || content.contains(k);
    }

    private static String parseType(String raw) {
        String t = trim(raw);
        if (t == null) {
            throw new BizException(BizException.BAD_REQUEST, "请选择类型（会议 MEETING / 任务 TASK）");
        }
        String up = t.toUpperCase(Locale.ROOT);
        if (!AttendRecord.TYPE_MEETING.equals(up) && !AttendRecord.TYPE_TASK.equals(up)) {
            throw new BizException(BizException.BAD_REQUEST,
                    "类型只能是 MEETING（会议）或 TASK（任务），实际为：" + raw);
        }
        return up;
    }

    /** 具体时间文本（§27.2.6）：可空；超长按列宽截断。 */
    private static String clipTimeText(String raw) {
        String t = trim(raw);
        if (t == null) {
            return null;
        }
        return t.length() <= MAX_TIME_TEXT ? t : t.substring(0, MAX_TIME_TEXT);
    }

    private static String requireContent(String raw) {
        String c = trim(raw);
        if (c == null) {
            throw new BizException(BizException.BAD_REQUEST, "请填写内容");
        }
        if (c.length() > MAX_CONTENT) {
            throw new BizException(BizException.BAD_REQUEST, "内容不能超过 " + MAX_CONTENT + " 字");
        }
        return c;
    }

    private static void checkRange(LocalDate start, LocalDate end) {
        if (start == null) {
            throw new BizException(BizException.BAD_REQUEST, "请选择开始日期");
        }
        if (end == null) {
            throw new BizException(BizException.BAD_REQUEST, "请选择结束日期");
        }
        if (end.isBefore(start)) {
            throw new BizException(BizException.BAD_REQUEST, "结束日期不能早于开始日期");
        }
    }

    private static LocalDate parseDate(String raw, String label, boolean required) {
        String s = trim(raw);
        if (s == null) {
            if (required) {
                throw new BizException(BizException.BAD_REQUEST, "请选择" + label);
            }
            return null;
        }
        if (s.length() > 10) {
            s = s.substring(0, 10);
        }
        s = s.replace('/', '-');
        try {
            return LocalDate.parse(s);
        } catch (DateTimeParseException e) {
            throw new BizException(BizException.BAD_REQUEST, label + "格式应为 yyyy-MM-dd，实际为：" + raw);
        }
    }

    private static String trim(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    /** 单元格文本（§27.2.6）：内容 + 换行 + 时间小字行；无时间时只有内容。 */
    private static String cellText(AttendRecord r) {
        String content = nullToEmpty(r.getContent());
        String t = trim(r.getTimeText());
        if (t == null) {
            return content;
        }
        return content.isEmpty() ? t : content + "\n" + t;
    }

    private AttendPerson mustGetPerson(Long personId, Long orgId) {
        return personRepo.findByIdAndOrgIdAndDeleted(personId, orgId, 0)
                .orElseThrow(() -> new BizException(BizException.BAD_REQUEST, "人员不存在或已删除"));
    }
}
