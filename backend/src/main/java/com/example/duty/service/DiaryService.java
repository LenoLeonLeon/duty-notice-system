package com.example.duty.service;

import com.example.duty.common.AuthContext;
import com.example.duty.entity.Notice;
import com.example.duty.entity.NoticeNode;
import com.example.duty.repo.NoticeNodeRepository;
import com.example.duty.repo.NoticeRepository;
import org.apache.poi.xwpf.usermodel.LineSpacingRule;
import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTInd;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPPr;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 值班日记导出（增补 v2 §22）。
 *
 * <p>三章口径全部按 §22.3 落地，绝不自创：
 * <ul>
 *   <li>一、已完成工作：整条 complete=1 且 completed_at 落在今天，只输出标题（节点完成不算）</li>
 *   <li>二、待完成工作：<b>notice_date = 今天</b> 且 complete=0（增补 v2 §24.1 覆盖 §22.3 的 created_at 口径）</li>
 *   <li>三、长期工作：<b>notice_date 早于今天</b> 且 complete=0（同上）</li>
 * </ul>
 * 所有查询都带 deleted=0；分组固定 安全生产 / 宣传文化 / 物资保障 / 其他；空分类不出小标题，空章节出占位行。
 */
@Service
public class DiaryService {

    private static final Logger log = LoggerFactory.getLogger(DiaryService.class);

    /** 业务口固定顺序（§22.3） */
    private static final List<String> CATEGORY_ORDER = List.of("安全生产", "宣传文化", "物资保障", "其他");
    /** 未分类/脏数据归到「其他」，保证不丢数据 */
    private static final String FALLBACK_CATEGORY = "其他";

    private static final DateTimeFormatter DAY_CN = DateTimeFormatter.ofPattern("yyyy年M月d日");
    private static final DateTimeFormatter GEN_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter NODE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** 排印：小二 18pt / 三号 16pt / 四号 14pt / 小四 12pt */
    private static final int SIZE_TITLE = 18;
    private static final int SIZE_CHAPTER = 16;
    private static final int SIZE_CATEGORY = 14;
    private static final int SIZE_BODY = 12;

    /** 正文中文字体（§22.4：仿宋_GB2312 / 宋体）；标题用宋体，字体不超出契约点名的两种 */
    private static final String FONT_BODY = "仿宋_GB2312";
    private static final String FONT_HEADING = "宋体";

    private static final String SEPARATOR = "────────────────────────";
    private static final String NONE_WITHIN_GROUP = "无";
    private static final String META_SEP = "  ｜";

    /** 带圈序号起点 ①（U+2460），①…⑳ 连续 20 个码位（增补 v2 §29.3） */
    private static final char CIRCLED_ONE = '\u2460';
    private static final int CIRCLED_MAX = 20;

    private final NoticeRepository noticeRepo;
    private final NoticeNodeRepository nodeRepo;

    public DiaryService(NoticeRepository noticeRepo, NoticeNodeRepository nodeRepo) {
        this.noticeRepo = noticeRepo;
        this.nodeRepo = nodeRepo;
    }

    // ==================== 数据模型 ====================

    /** 一条日记条目：通知 + 它的全部节点（已按节点时间升序） */
    private record Entry(Notice notice, List<NoticeNode> nodes) {
    }

    /** 一个业务口分组 */
    private record Group(String category, List<Entry> entries) {
    }

    /** 一篇日记的全部内容 */
    public record Diary(LocalDate day, LocalDateTime generatedAt,
                        List<Entry> completed, List<Entry> pending, List<Entry> longTerm) {
    }

    // ==================== 取数 ====================

    /** 按 §22.3 口径取出今天这一篇日记的数据。 */
    public Diary load() {
        LocalDate today = LocalDate.now();
        LocalDateTime from = today.atStartOfDay();
        // 半开区间：今天 00:00:00 ≤ t < 明天 00:00:00，等价于「落在今天 00:00–23:59」
        LocalDateTime to = today.plusDays(1).atStartOfDay();

        List<Notice> completed = noticeRepo.findCompletedBetween(from, to);
        // 二/三章按通知日期（notice_date）判定，§24.1 覆盖 §22.3 的 created_at 口径
        List<Notice> pending = noticeRepo.findUnfinishedByNoticeDate(today);
        List<Notice> longTerm = noticeRepo.findUnfinishedBeforeNoticeDate(today);

        // 增补 v2 §25.7：PRIVATE（部门/技术组录入，仅录入人可见）不进中心级值班日记
        completed = new ArrayList<>(completed.stream().filter(n -> !n.isPrivateScope()).toList());
        pending = new ArrayList<>(pending.stream().filter(n -> !n.isPrivateScope()).toList());
        longTerm = new ArrayList<>(longTerm.stream().filter(n -> !n.isPrivateScope()).toList());

        Map<Long, List<NoticeNode>> nodesByNotice = loadNodes(completed, pending, longTerm);
        Diary diary = new Diary(today, LocalDateTime.now(),
                toEntries(completed, nodesByNotice),
                toEntries(pending, nodesByNotice),
                toEntries(longTerm, nodesByNotice));
        log.info("值班日记取数 day={} 已完成 {} 项 / 待完成 {} 项 / 长期 {} 项",
                today, diary.completed().size(), diary.pending().size(), diary.longTerm().size());
        return diary;
    }

    private Map<Long, List<NoticeNode>> loadNodes(List<Notice>... lists) {
        List<Long> ids = new ArrayList<>();
        for (List<Notice> list : lists) {
            for (Notice n : list) {
                ids.add(n.getId());
            }
        }
        Map<Long, List<NoticeNode>> out = new HashMap<>();
        if (ids.isEmpty()) {
            return out;
        }
        for (NoticeNode nd : nodeRepo.findByNoticeIdInOrderByNodeTimeAscIdAsc(ids)) {
            out.computeIfAbsent(nd.getNoticeId(), k -> new ArrayList<>()).add(nd);
        }
        return out;
    }

    /** 组内排序：有节点的按最近节点时间升序，无节点的排最后；同序按 created_at 倒序。 */
    private List<Entry> toEntries(List<Notice> notices, Map<Long, List<NoticeNode>> nodesByNotice) {
        List<Entry> list = new ArrayList<>();
        for (Notice n : notices) {
            list.add(new Entry(n, nodesByNotice.getOrDefault(n.getId(), List.of())));
        }
        list.sort(DIARY_ORDER);
        return list;
    }

    private static final Comparator<Entry> DIARY_ORDER = (a, b) -> {
        LocalDateTime ka = activeNodeTime(a.nodes());
        LocalDateTime kb = activeNodeTime(b.nodes());
        if (ka == null && kb == null) {
            return createdAtDesc(a, b);
        }
        if (ka == null) {
            return 1;
        }
        if (kb == null) {
            return -1;
        }
        int c = ka.compareTo(kb);
        return c != 0 ? c : createdAtDesc(a, b);
    };

    private static int createdAtDesc(Entry a, Entry b) {
        LocalDateTime ca = a.notice().getCreatedAt();
        LocalDateTime cb = b.notice().getCreatedAt();
        if (ca == null && cb == null) {
            return Long.compare(b.notice().getId(), a.notice().getId());
        }
        if (ca == null) {
            return 1;
        }
        if (cb == null) {
            return -1;
        }
        int c = cb.compareTo(ca);
        return c != 0 ? c : Long.compare(b.notice().getId(), a.notice().getId());
    }

    /** 「最近节点」沿用 §18 的既有口径：第一个未完成节点；全部完成则取最后一个节点。 */
    private static LocalDateTime activeNodeTime(List<NoticeNode> nodes) {
        if (nodes == null || nodes.isEmpty()) {
            return null;
        }
        for (NoticeNode nd : nodes) {
            if (!Boolean.TRUE.equals(nd.getDone()) && nd.getNodeTime() != null) {
                return nd.getNodeTime();
            }
        }
        return nodes.get(nodes.size() - 1).getNodeTime();
    }

    /** 按固定顺序分组；空分组直接不产出（不输出空小标题）。 */
    private List<Group> group(List<Entry> entries) {
        Map<String, List<Entry>> buckets = new LinkedHashMap<>();
        for (String c : CATEGORY_ORDER) {
            buckets.put(c, new ArrayList<>());
        }
        for (Entry e : entries) {
            String c = e.notice().getCategory();
            String key = c != null && CATEGORY_ORDER.contains(c.trim()) ? c.trim() : FALLBACK_CATEGORY;
            buckets.get(key).add(e);
        }
        List<Group> out = new ArrayList<>();
        for (String c : CATEGORY_ORDER) {
            List<Entry> list = buckets.get(c);
            if (!list.isEmpty()) {
                out.add(new Group(c, list));
            }
        }
        return out;
    }

    // ==================== 今日统计（增补 v2 §28.4） ====================

    /**
     * 今日统计：{@code entered / completedTotal / completedToday / completedPrev / received /
     * byCategory{安全生产|宣传文化|物资保障|其他:{entered,completed}}}。
     *
     * <p>统计口径与列表完全一致：排除软删除、{@code PRIVATE} 仅创建者可见、
     * {@code DEPT} 只看接收单位含本单位的通知（{@code HQ}/{@code ADMIN} 不做接收单位过滤）。
     */
    @Transactional(readOnly = true)
    public Map<String, Object> summary(LocalDate day) {
        AuthContext.CurrentUser u = AuthContext.require();
        LocalDate d = day == null ? LocalDate.now() : day;
        // 中心/管理员：不按接收单位过滤（0）；部门：本单位；部门未绑单位：-1（必然空）
        long orgFilter = 0L;
        if (u.isUnit()) {
            orgFilter = u.orgId() == null ? -1L : u.orgId();
        }

        Map<String, long[]> buckets = new LinkedHashMap<>();
        for (String c : CATEGORY_ORDER) {
            buckets.put(c, new long[2]); // [entered, completed]
        }
        long entered = 0L;
        for (Object[] row : noticeRepo.countEnteredByCategory(d, u.userId(), orgFilter)) {
            long n = num(row[1]);
            buckets.computeIfAbsent(keyOf(row[0]), k -> new long[2])[0] += n;
            entered += n;
        }
        long completedTotal = 0L;
        long completedToday = 0L;
        long completedPrev = 0L;
        for (Object[] row : noticeRepo.countCompletedByCategory(d,
                d.atStartOfDay(), d.plusDays(1).atStartOfDay(), u.userId(), orgFilter)) {
            long today = num(row[1]);
            long prev = num(row[2]);
            long total = num(row[3]);
            buckets.computeIfAbsent(keyOf(row[0]), k -> new long[2])[1] += total;
            completedToday += today;
            completedPrev += prev;
            completedTotal += total;
        }

        Map<String, Object> byCategory = new LinkedHashMap<>();
        for (Map.Entry<String, long[]> e : buckets.entrySet()) {
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("entered", e.getValue()[0]);
            one.put("completed", e.getValue()[1]);
            byCategory.put(e.getKey(), one);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("date", d.toString());
        out.put("entered", entered);
        out.put("completedTotal", completedTotal);
        out.put("completedToday", completedToday);
        out.put("completedPrev", completedPrev);
        // 口径 = 当日录入数，单独列出便于阅读（§28.4）
        out.put("received", entered);
        out.put("byCategory", byCategory);

        // 完结率口径（增补 v2 §29.3）：累计已完成 / 累计接收，截至当日、含当日；
        // 分母为 0 时 completionRate = null（文档里写「暂无数据」）。
        long cumEntered = noticeRepo.countCumulativeEntered(d, u.userId(), orgFilter);
        long cumCompleted = noticeRepo.countCumulativeCompleted(d, d.plusDays(1).atStartOfDay(),
                u.userId(), orgFilter);
        out.put("cumEntered", cumEntered);
        out.put("cumCompleted", cumCompleted);
        out.put("completionRate", completionRate(cumCompleted, cumEntered));
        log.info("值班日记统计 day={} 录入 {} / 完成 {}（当日 {} + 前期 {}）/ 累计 {} 收 {} 完 完结率 {}",
                d, entered, completedTotal, completedToday, completedPrev,
                cumEntered, cumCompleted, out.get("completionRate"));
        return out;
    }

    /**
     * 完结率（§29.3）：{@code 累计已完成 / 累计接收}，一位小数、四舍五入；分母 0 返回 null。
     */
    static Double completionRate(long completed, long entered) {
        if (entered <= 0) {
            return null;
        }
        BigDecimal pct = BigDecimal.valueOf(completed)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(entered), 1, RoundingMode.HALF_UP);
        return pct.doubleValue();
    }

    private static long num(Object v) {
        return v instanceof Number n ? n.longValue() : 0L;
    }

    private static String keyOf(Object category) {
        String c = category == null ? null : String.valueOf(category).trim();
        return c != null && CATEGORY_ORDER.contains(c) ? c : FALLBACK_CATEGORY;
    }

    /**
     * 今日统计（增补 v2 §29.3）：<b>不输出表格</b>，改写成一段中文描述。
     * <p>格式固定，数字口径全部来自 {@link #summary(LocalDate)}，与列表一致：
     * <pre>今日共接收通知 5 件，其中安全生产 1 件、宣传文化 1 件、物资保障 3 件、其他 0 件；
     * 当日完成 2 件（其中当日工作 1 件、前期工作 1 件）。
     * 截至今日累计接收通知 45 件，已完成 12 件，通知完结率 26.7%。</pre>
     */
    private void writeSummaryParagraph(XWPFDocument doc, Map<String, Object> summary) {
        addHeading(doc, "今日统计", SIZE_CATEGORY);
        addPlain(doc, summaryText(summary), SIZE_BODY, false, ParagraphAlignment.LEFT, true);
    }

    /** 把统计数字拼成那一段话（§29.3 规定的句式与口径）。 */
    static String summaryText(Map<String, Object> summary) {
        @SuppressWarnings("unchecked")
        Map<String, Map<String, Object>> byCategory =
                (Map<String, Map<String, Object>>) summary.get("byCategory");
        StringBuilder sb = new StringBuilder();
        sb.append("今日共接收通知 ").append(str(summary.get("entered"))).append(" 件，其中");
        for (int i = 0; i < CATEGORY_ORDER.size(); i++) {
            String c = CATEGORY_ORDER.get(i);
            Map<String, Object> one = byCategory == null ? null : byCategory.get(c);
            if (i > 0) {
                sb.append('、');
            }
            sb.append(c).append(' ').append(str(one == null ? null : one.get("entered"))).append(" 件");
        }
        sb.append("；当日完成 ").append(str(summary.get("completedTotal")))
                .append(" 件（其中当日工作 ").append(str(summary.get("completedToday")))
                .append(" 件、前期工作 ").append(str(summary.get("completedPrev"))).append(" 件）。")
                .append("截至今日累计接收通知 ").append(str(summary.get("cumEntered")))
                .append(" 件，已完成 ").append(str(summary.get("cumCompleted")))
                .append(" 件，通知完结率 ");
        Object rate = summary.get("completionRate");
        sb.append(rate == null ? "暂无数据" : rate + "%").append('。');
        return sb.toString();
    }

    private static String str(Object v) {
        return v == null ? "0" : String.valueOf(v);
    }

    // ==================== docx 生成 ====================

    /** 生成 .docx 字节流。 */
    public byte[] buildDocx() {
        Diary diary = load();
        try (XWPFDocument doc = new XWPFDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 16)) {
            // 页标题：小二加粗居中
            addTitle(doc, "值班日记（" + diary.day().format(DAY_CN) + "）");
            addPlain(doc, "生成时间：" + diary.generatedAt().format(GEN_TIME), SIZE_BODY, false,
                    ParagraphAlignment.LEFT, false);
            addPlain(doc, SEPARATOR, SIZE_BODY, false, ParagraphAlignment.LEFT, false);

            // 增补 v2 §29.3：统计改成一段中文描述（不再输出表格）
            writeSummaryParagraph(doc, summary(diary.day()));
            addPlain(doc, SEPARATOR, SIZE_BODY, false, ParagraphAlignment.LEFT, false);

            writeChapter(doc, "一、已完成工作", diary.completed(), true, "本日无已完成工作。");
            writeChapter(doc, "二、待完成工作", diary.pending(), false, "本日无待完成工作。");
            writeChapter(doc, "三、长期工作", diary.longTerm(), false, "本日无长期工作。");

            doc.write(out);
            byte[] bytes = out.toByteArray();
            log.info("值班日记 docx 生成完成：{} 字节", bytes.length);
            return bytes;
        } catch (IOException e) {
            throw new UncheckedIOException("生成值班日记失败", e);
        }
    }

    /**
     * 写一个章节。
     *
     * <p>增补 v2 §29.3：章节内所有条目统一加带圈序号，序号在<b>整章</b>内连续
     * （跨业务口继续累加，不按小标题重排）。
     *
     * @param titleOnly true = 只输出标题（已完成章节）
     * @param emptyHint 整章无数据时的占位文案
     */
    private void writeChapter(XWPFDocument doc, String chapter, List<Entry> entries,
                              boolean titleOnly, String emptyHint) {
        addHeading(doc, chapter, SIZE_CHAPTER);
        List<Group> groups = group(entries);
        if (groups.isEmpty()) {
            addPlain(doc, emptyHint, SIZE_BODY, false, ParagraphAlignment.LEFT, true);
            return;
        }
        int no = 0;
        for (Group g : groups) {
            addHeading(doc, "【" + g.category() + "】", SIZE_CATEGORY);
            if (g.entries().isEmpty()) {
                addPlain(doc, NONE_WITHIN_GROUP, SIZE_BODY, false, ParagraphAlignment.LEFT, true);
                continue;
            }
            for (Entry e : g.entries()) {
                writeEntry(doc, e, titleOnly, ++no);
            }
        }
    }

    /** 带圈序号（§29.3）：1…20 → ①…⑳，超过 20 退回 {@code (21)} 纯文本兜底。 */
    static String entryNo(int no) {
        if (no >= 1 && no <= CIRCLED_MAX) {
            return String.valueOf((char) (CIRCLED_ONE + no - 1));
        }
        return "(" + no + ")";
    }

    private void writeEntry(XWPFDocument doc, Entry e, boolean titleOnly, int no) {
        Notice n = e.notice();
        String title = n.getTitle() == null || n.getTitle().isBlank() ? "（无标题）" : n.getTitle().trim();
        addPlain(doc, entryNo(no) + " " + title, SIZE_BODY, false, ParagraphAlignment.LEFT, true);
        if (titleOnly) {
            return;
        }
        // 分类 ｜ 时间节点 ｜ 备注
        StringBuilder meta = new StringBuilder("分类：").append(label(n.getCategory()));
        List<String> times = new ArrayList<>();
        for (NoticeNode nd : e.nodes()) {
            if (nd.getNodeTime() != null) {
                times.add(nd.getNodeTime().format(NODE_TIME));
            }
        }
        meta.append(META_SEP).append("时间节点：")
                .append(times.isEmpty() ? NONE_WITHIN_GROUP : String.join("、", times));
        String note = n.getNote() == null ? "" : n.getNote().trim();
        meta.append(META_SEP).append("备注：").append(note.isEmpty() ? NONE_WITHIN_GROUP : note);
        addPlain(doc, meta.toString(), SIZE_BODY, false, ParagraphAlignment.LEFT, true);

        // 完整正文：保留原文换行，一行一段
        String content = n.getContent();
        if (content == null || content.isEmpty()) {
            addPlain(doc, "（无正文）", SIZE_BODY, false, ParagraphAlignment.LEFT, true);
            return;
        }
        for (String line : content.split("\r?\n", -1)) {
            addPlain(doc, line, SIZE_BODY, false, ParagraphAlignment.LEFT, true);
        }
    }

    private static String label(String category) {
        return category == null || category.isBlank() ? FALLBACK_CATEGORY : category.trim();
    }

    // ==================== 段落工具 ====================

    /** 页标题：小二加粗居中。 */
    private void addTitle(XWPFDocument doc, String text) {
        XWPFParagraph p = doc.createParagraph();
        p.setAlignment(ParagraphAlignment.CENTER);
        p.setSpacingAfter(120);
        XWPFRun r = p.createRun();
        applyFont(r, FONT_HEADING, SIZE_TITLE, true);
        r.setText(text);
    }

    /** 章节标题（三号）/ 分类小标题（四号）：加粗，段前后留白。 */
    private void addHeading(XWPFDocument doc, String text, int size) {
        XWPFParagraph p = doc.createParagraph();
        p.setAlignment(ParagraphAlignment.LEFT);
        p.setSpacingBefore(120);
        p.setSpacingAfter(60);
        XWPFRun r = p.createRun();
        applyFont(r, FONT_HEADING, size, true);
        r.setText(text);
    }

    /**
     * 正文段落：仿宋_GB2312 小四、行距 1.5；indent=true 时首行缩进 2 字符。
     */
    private void addPlain(XWPFDocument doc, String text, int size, boolean bold,
                          ParagraphAlignment align, boolean indent) {
        XWPFParagraph p = doc.createParagraph();
        p.setAlignment(align);
        p.setSpacingBetween(1.5, LineSpacingRule.AUTO);
        if (indent) {
            setFirstLineIndentChars(p, 2);
        }
        XWPFRun r = p.createRun();
        applyFont(r, FONT_BODY, size, bold);
        // 空行也要占位（保留原文换行）
        r.setText(text == null ? "" : text);
    }

    private static void applyFont(XWPFRun r, String font, int sizePt, boolean bold) {
        r.setFontFamily(font, XWPFRun.FontCharRange.eastAsia);
        r.setFontFamily(font);
        r.setFontSize(sizePt);
        r.setBold(bold);
    }

    /** 首行缩进 2 字符：写 w:ind/@w:firstLineChars=200，Word 按字符数计算。 */
    private static void setFirstLineIndentChars(XWPFParagraph p, int chars) {
        CTPPr ppr = p.getCTP().isSetPPr() ? p.getCTP().getPPr() : p.getCTP().addNewPPr();
        CTInd ind = ppr.isSetInd() ? ppr.getInd() : ppr.addNewInd();
        ind.setFirstLineChars(BigInteger.valueOf(chars * 100L));
        ind.setFirstLine(BigInteger.valueOf(chars * SIZE_BODY * 20L));
    }
}
