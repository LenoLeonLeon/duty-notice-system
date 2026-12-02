package com.example.duty.service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 时间解析器（契约第 4 节 + 增补 v2 §24.2）。
 * <p>支持：2026.11.20 / 26.11.20 / 2026-11-20 / 11.20 / 11-20 / 11/20 / 11月20日 /
 * 今天 / 明天 / 后天 / 周五 / 本周五 / 下周三 / 本月底 / 月初 / 下个月；可混写说明文字。
 * <p>无年份按基准日的年份；带时刻（HH:mm、HH时、上午9点、下午3点）用之，无时刻取当天 23:59:59。
 *
 * <p><b>基准日期（§24.2）</b>：所有相对表达（今天/明天/后天/本周X/下周X/月底/月初/下个月）
 * 一律以调用方传入的 {@code baseDate} 推算，绝不使用系统当天。基准日 = 该通知的 noticeDate。
 * <ul>
 *   <li>「周五」= 基准日所在那一周的周五（增补 v2 §25.6 覆盖 §24.2 的周末顺延规则：
 *       周六/周日的基准日仍算同一 ISO 周，要跨周请写「下周五」）</li>

 *   <li>纯年份（{@code 2026}、{@code 2026年}）不构成时间节点，不产出候选</li>
 *   <li>模糊表述（近期、择日、另行通知、适时、待定、抓紧、尽快…）不产出候选</li>
 * </ul>
 */
public final class DateParser {

    /** 统一输出格式 */
    public static final DateTimeFormatter OUT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** 全部支持的输入格式说明（错误提示/前端提示共用） */
    public static final String SUPPORTED_HINT =
            "2026.11.20、26.11.20、2026-11-20、11.20、11-20、11/20、11月20日、今天、明天、后天、"
                    + "周五、本周五、下周三、本月底、月初、下个月";

    /**
     * 模糊表述（§24.2）：出现即不产出时间节点，绝不编造日期。
     * 用等长空格遮蔽，保持字符下标不变，便于标签定位仍作用在原文上。
     */
    private static final Pattern P_FUZZY = Pattern.compile(
            "近期|近日|目前|择日|择期|另行通知|另行安排|另行明确|另行组织|适时|待定|抓紧|尽快|随后|稍后|视情");

    private DateParser() {
    }

    /** 「周五」「本月底」这类表达是否存在模糊字眼（供调用方记日志）。 */
    public static boolean hasFuzzy(String text) {
        return text != null && P_FUZZY.matcher(text).find();
    }

    /** 把模糊字眼替换成等长空格：候选收集时不会被它们误伤，字符下标不变。 */
    private static String maskFuzzy(String text) {
        Matcher m = P_FUZZY.matcher(text);
        if (!m.find()) {
            return text;
        }
        StringBuilder sb = new StringBuilder(text);
        m.reset();
        while (m.find()) {
            for (int i = m.start(); i < m.end(); i++) {
                sb.setCharAt(i, ' ');
            }
        }
        return sb.toString();
    }

    /**
     * 基准日所在周的周一（增补 v2 §25.6，覆盖 §24.2 的周末顺延规则）。
     * <p>「所在周」按 ISO 周计算：周一为一周之始，所以周六/周日的周一仍在同一周内，
     * 这样「周三」在任何基准日都等于**基准日所在周**的周三。需跨周时用「下周三 / 上周三」。
     */
    public static LocalDate weekMonday(LocalDate baseDate) {
        return baseDate.with(DayOfWeek.MONDAY);
    }

    /** 「月初」：基准月 1 日；基准日已过 1 日则取下一个月的 1 日（保证不产出过期节点）。 */
    private static LocalDate monthStart(LocalDate baseDate) {
        LocalDate first = baseDate.withDayOfMonth(1);
        return first.isBefore(baseDate) ? first.plusMonths(1) : first;
    }

    /** 解析成功的结果。 */
    public record Parsed(LocalDateTime time, String matchedText, int start, int end, String hint) {

        /** parseAll 场景下 hint 承载的是「节点标签」语义，这里给个明确别名。 */
        public String label() {
            return hint;
        }
    }

    /** 解析失败，带明确错误位置（1 基字符下标；-1 表示整段文本）。 */
    public static class DateParseException extends RuntimeException {
        private final int position;

        public DateParseException(int position, String message) {
            super(message);
            this.position = position;
        }

        public int getPosition() {
            return position;
        }
    }

    // ---------------- 正则 ----------------
    private static final Pattern P_Y4 = Pattern.compile(
            "(\\d{4})\\s*[.\\-/年]\\s*(\\d{1,2})\\s*[.\\-/月]\\s*(\\d{1,2})\\s*日?");
    private static final Pattern P_Y2_CN = Pattern.compile(
            "(\\d{2})\\s*年\\s*(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*日?");
    private static final Pattern P_Y2 = Pattern.compile(
            "(\\d{2})\\s*[.\\-/]\\s*(\\d{1,2})\\s*[.\\-/]\\s*(\\d{1,2})");
    private static final Pattern P_CN = Pattern.compile(
            "(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*日");
    private static final Pattern P_MD = Pattern.compile(
            "(\\d{1,2})\\s*[.\\-/]\\s*(\\d{1,2})(?![\\d.\\-/])");

    /** HH:mm / HH:mm:ss */
    private static final Pattern T_COLON = Pattern.compile(
            "(\\d{1,2})\\s*[:：]\\s*(\\d{1,2})(?:\\s*[:：]\\s*(\\d{1,2}))?");
    /** 上午9点 / 下午3点 / 15时 / 9点30分 / 11时 */
    private static final Pattern T_CN = Pattern.compile(
            "(上午|下午|晚上|傍晚|中午|凌晨|早上|清晨)?\\s*(\\d{1,2})\\s*[点时](?:\\s*(\\d{1,2})\\s*分?)?(?!\\s*[\\d])");

    private static final String[] CN_DIGITS = {"一", "二", "三", "四", "五", "六", "日", "天"};
    private static final String[] WEEK_PREFIX = {"本周", "这周", "下周", "下下周", "上周"};
    /** 光写星期的前缀（§24.2「周五」「星期三」「礼拜天」） */
    private static final String[] WEEK_DAY_PREFIX = {"周", "星期", "礼拜"};
    /** 带这些前缀的星期表达已由 {@link #WEEK_PREFIX} 覆盖，裸词不再重复产出 */
    private static final String[] WEEK_PREFIX_SHADOW = {"本", "这", "下", "上", "每", "逢"};
    /** 关键词前面是这些限定字时不重复产出（「大后天」含「后天」、「本月底」含「月底」） */
    private static final String SHADOW_CHARS = "大昨本这下上";

    // ---------------- 对外 API ----------------

    /** 以系统当天为基准解析。 */
    public static Parsed parse(String text) {
        return parse(text, LocalDate.now());
    }

    /** 以指定基准日期解析（§24.2：基准日 = 通知的 noticeDate，缺省今天）。 */
    public static Parsed parse(String text, LocalDate baseDate) {
        if (text == null || text.isBlank()) {
            throw new DateParseException(-1, "时间为空，请填写如：" + SUPPORTED_HINT);
        }
        LocalDate today = baseDate == null ? LocalDate.now() : baseDate;
        List<Cand> cands = gather(text, today);
        if (cands.isEmpty()) {
            throw new DateParseException(-1,
                    "未识别出日期「" + abbreviate(text) + "」，支持格式：" + SUPPORTED_HINT);
        }
        cands.sort(Comparator.comparingInt(Cand::start).thenComparingInt(Cand::prio));
        Cand best = cands.get(0);
        if (best.error() != null) {
            throw new DateParseException(best.start(),
                    "第 " + (best.start() + 1) + " 个字符起「" + best.raw() + "」" + best.error());
        }
        // 时刻只在日期所在的分句内找，避免误取到别的分句的时间
        int cStart = clauseStart(text, best.start());
        int cEnd = clauseEnd(text, best.end());
        LocalTime time = findTime(text, cStart, cEnd);
        if (time == null) {
            time = LocalTime.of(23, 59, 59);
        }
        LocalDateTime ldt = LocalDateTime.of(best.date(), time);
        String hint = "→ " + ldt.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                + "（" + (best.raw().contains("月") || best.raw().contains(".")
                || best.raw().contains("-") || best.raw().contains("/") ? "今年" : "相对日期") + "）";
        return new Parsed(ldt, best.raw(), best.start(), best.end(), hint);
    }

    /** 宽松解析：失败返回 null，不抛异常。 */
    public static Parsed tryParse(String text) {
        return tryParse(text, LocalDate.now());
    }

    /** 宽松解析（指定基准日）：失败返回 null，不抛异常。 */
    public static Parsed tryParse(String text, LocalDate baseDate) {
        try {
            return parse(text, baseDate);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * 从一段正文中抽取全部可识别时间（按出现顺序去重），供 AI 回退规则使用。
     */
    public static List<Parsed> parseAll(String text) {
        return parseAll(text, LocalDate.now());
    }

    /**
     * 从一段正文中抽取全部可识别时间（指定基准日）。
     * <p>§24.2：相对表达全部按 {@code baseDate} 推算；纯年份与模糊表述不产出候选。
     */
    public static List<Parsed> parseAll(String text, LocalDate baseDate) {
        List<Parsed> result = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return result;
        }
        LocalDate today = baseDate == null ? LocalDate.now() : baseDate;
        List<Cand> cands = gather(text, today);
        cands.sort(Comparator.comparingInt(Cand::start).thenComparingInt(Cand::prio));
        Set<LocalDate> seen = new LinkedHashSet<>();
        for (Cand c : cands) {
            if (c.error() != null || !seen.add(c.date())) {
                continue;
            }
            int clauseEnd = clauseEnd(text, c.end());
            LocalTime t = findTime(text, c.end(), clauseEnd);
            LocalDateTime ldt = LocalDateTime.of(c.date(), t == null ? LocalTime.of(23, 59, 59) : t);
            result.add(new Parsed(ldt, c.raw(), c.start(), c.end(), labelAfter(text, c.end())));
        }
        result.sort(Comparator.comparing(Parsed::start));
        return result;
    }

    /** 取日期候选后面的一小段文字作为节点标签（如「11.20 前上报」→「上报」）。 */
    private static String labelAfter(String text, int from) {
        if (from >= text.length()) {
            return "时间节点";
        }
        int end = Math.min(text.length(), from + 24);
        String seg = text.substring(from, end);
        String cleaned = seg.replaceAll("^[\\s，,。.；;、:：的]+", "");
        cleaned = cleaned.replaceAll("^(之前|以前|前|截止|截至|内)", "");
        int cut = cleaned.length();
        for (int i = 0; i < cleaned.length(); i++) {
            char ch = cleaned.charAt(i);
            if ("，,。.；;、\n\r".indexOf(ch) >= 0) {
                cut = i;
                break;
            }
        }
        cleaned = cleaned.substring(0, Math.min(cut, 16)).trim();
        return cleaned.isEmpty() ? "时间节点" : cleaned;
    }

    /** 日期所在分句的起点（上一个标点之后）。 */
    private static int clauseStart(String text, int pos) {
        for (int i = pos - 1; i >= 0; i--) {
            char ch = text.charAt(i);
            if ("，,。；;、\n\r".indexOf(ch) >= 0) {
                return i + 1;
            }
        }
        return 0;
    }

    private static int clauseEnd(String text, int from) {
        int limit = Math.min(text.length(), from + 16);
        for (int i = from; i < limit; i++) {
            char ch = text.charAt(i);
            if ("，,。；;、\n\r".indexOf(ch) >= 0) {
                return i;
            }
        }
        return limit;
    }

    /** 查找 [from, to) 区间内的时刻；无则 null；有但非法则抛错。 */
    private static LocalTime findTime(String text, int from, int to) {
        if (to <= from) {
            return null;
        }
        String seg = text.substring(from, to);
        Tv a = null;
        Tv b = null;
        Matcher m = T_COLON.matcher(seg);
        if (m.find()) {
            int h = Integer.parseInt(m.group(1));
            int mi = Integer.parseInt(m.group(2));
            int se = m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
            String raw = m.group();
            if (h > 23 || mi > 59 || se > 59) {
                throw new DateParseException(from + m.start(),
                        "第 " + (from + m.start() + 1) + " 个字符起「" + raw + "」不是合法时刻（时 0-23，分 0-59）");
            }
            a = new Tv(m.start(), from + m.start(), raw, LocalTime.of(h, mi, se));
        }
        Matcher m2 = T_CN.matcher(seg);
        if (m2.find()) {
            String prefix = m2.group(1);
            int h = Integer.parseInt(m2.group(2));
            int mi = m2.group(3) == null ? 0 : Integer.parseInt(m2.group(3));
            String raw = m2.group();
            if (prefix != null) {
                if (prefix.equals("上午") || prefix.equals("早上") || prefix.equals("清晨")
                        || prefix.equals("凌晨")) {
                    if (h == 12) {
                        h = 0;
                    }
                } else if (prefix.equals("下午") || prefix.equals("晚上") || prefix.equals("傍晚")) {
                    if (h < 12) {
                        h += 12;
                    }
                } else if (prefix.equals("中午")) {
                    if (h < 6) {
                        h += 12;
                    }
                }
            }
            if (h > 23 || mi > 59) {
                throw new DateParseException(from + m2.start(),
                        "第 " + (from + m2.start() + 1) + " 个字符起「" + raw + "」不是合法时刻（时 0-23，分 0-59）");
            }
            b = new Tv(m2.start(), from + m2.start(), raw, LocalTime.of(h, mi));
        }
        Tv best = null;
        if (a != null) {
            best = a;
        }
        if (b != null && (best == null || b.relStart() < best.relStart())) {
            best = b;
        }
        return best == null ? null : best.time();
    }

    private record Tv(int relStart, int absStart, String raw, LocalTime time) {
    }

    // ---------------- 候选收集 ----------------

    private record Cand(int start, int end, int prio, String raw, LocalDate date, String error) {
    }

    private static List<Cand> gather(String rawText, LocalDate today) {
        // §24.2：模糊表述先遮蔽，绝不为它们编造日期
        String text = maskFuzzy(rawText);
        List<Cand> out = new ArrayList<>();

        Matcher m = P_Y4.matcher(text);
        while (m.find()) {
            out.add(numeric(m, 0, today, -1));
        }
        m = P_Y2_CN.matcher(text);
        while (m.find()) {
            out.add(numeric(m, 1, today, 2000));
        }
        m = P_Y2.matcher(text);
        while (m.find()) {
            out.add(numeric(m, 1, today, 2000));
        }
        m = P_CN.matcher(text);
        while (m.find()) {
            int month = Integer.parseInt(m.group(1));
            int day = Integer.parseInt(m.group(2));
            out.add(build(m.start(), m.end(), 2, m.group(), today.getYear(), month, day));
        }
        m = P_MD.matcher(text);
        while (m.find()) {
            int month = Integer.parseInt(m.group(1));
            int day = Integer.parseInt(m.group(2));
            out.add(build(m.start(), m.end(), 3, m.group(), today.getYear(), month, day));
        }
        // 关键字
        addKeyword(out, text, "大后天", today.plusDays(3));
        addKeyword(out, text, "后天", today.plusDays(2));
        addKeyword(out, text, "明天", today.plusDays(1));
        addKeyword(out, text, "今天", today);
        addKeyword(out, text, "今日", today);
        addKeyword(out, text, "本月底", today.with(TemporalAdjusters.lastDayOfMonth()));
        addKeyword(out, text, "月底", today.with(TemporalAdjusters.lastDayOfMonth()));
        addKeyword(out, text, "下月底", today.with(TemporalAdjusters.lastDayOfMonth()).plusMonths(1));
        addKeyword(out, text, "本月初", monthStart(today));
        addKeyword(out, text, "月初", monthStart(today));
        addKeyword(out, text, "下个月", monthStart(today));

        // §25.6：「周三」= 基准日所在周的周三；「下周三 / 上周三」= 下一 / 上一周
        LocalDate monday = weekMonday(today);
        for (String prefix : WEEK_PREFIX) {
            for (int i = 0; i < CN_DIGITS.length; i++) {
                String token = prefix + CN_DIGITS[i];
                // 一~六 = 1~6；日/天 都表示周日 = 7
                int targetDow = i == 7 ? 7 : i + 1;
                int weeks = switch (prefix) {
                    case "下周" -> 1;
                    case "下下周" -> 2;
                    case "上周" -> -1;
                    default -> 0;
                };
                addKeyword(out, text, token, monday.plusWeeks(weeks).plusDays(targetDow - 1L));
            }
        }
        // 光写「周五」「星期三」「礼拜天」也按基准周推算
        addBareWeekday(out, text, monday);
        return out;
    }

    /** 光秃秃的星期表达（周X / 星期X / 礼拜X），按基准周推算；带「本/这/下/上」前缀的由上面处理。 */
    private static void addBareWeekday(List<Cand> out, String text, LocalDate monday) {
        for (String prefix : WEEK_DAY_PREFIX) {
            for (int i = 0; i < CN_DIGITS.length; i++) {
                String token = prefix + CN_DIGITS[i];
                int targetDow = i == 7 ? 7 : i + 1;
                LocalDate date = monday.plusDays(targetDow - 1L);
                int idx = text.indexOf(token);
                while (idx >= 0) {
                    // 「本周五」的「周五」、「下周三」的「周三」已被带前缀的候选覆盖，这里跳过
                    boolean shadowed = false;
                    for (String s : WEEK_PREFIX_SHADOW) {
                        if (idx >= s.length() && text.startsWith(s, idx - s.length())) {
                            shadowed = true;
                            break;
                        }
                    }
                    if (!shadowed) {
                        out.add(new Cand(idx, idx + token.length(), 4, token, date, null));
                    }
                    idx = text.indexOf(token, idx + 1);
                }
            }
        }
    }

    private static void addKeyword(List<Cand> out, String text, String token, LocalDate date) {
        int idx = text.indexOf(token);
        while (idx >= 0) {
            // 「大后天」里含有「后天」、「本月底」里含有「月底」：前一个字是限定词就跳过该误匹配
            boolean shadowed = idx > 0 && SHADOW_CHARS.indexOf(text.charAt(idx - 1)) >= 0;
            if (!shadowed) {
                out.add(new Cand(idx, idx + token.length(), 4, token, date, null));
            }
            idx = text.indexOf(token, idx + 1);
        }
    }

    private static Cand numeric(Matcher m, int prio, LocalDate today, int yearBase) {
        int y = Integer.parseInt(m.group(1));
        int month = Integer.parseInt(m.group(2));
        int day = Integer.parseInt(m.group(3));
        int year = yearBase > 0 ? yearBase + y : y;
        return build(m.start(), m.end(), prio, m.group(), year, month, day);
    }

    private static Cand build(int start, int end, int prio, String raw, int year, int month, int day) {
        if (month < 1 || month > 12) {
            return new Cand(start, end, prio, raw, null, "月份 " + month + " 超出 1-12 范围");
        }
        if (day < 1 || day > 31) {
            return new Cand(start, end, prio, raw, null, "日期 " + day + " 超出 1-31 范围");
        }
        try {
            return new Cand(start, end, prio, raw, LocalDate.of(year, month, day), null);
        } catch (RuntimeException e) {
            return new Cand(start, end, prio, raw, null, "该月不存在 " + day + " 日");
        }
    }

    private static String abbreviate(String text) {
        String t = text.replaceAll("\\s+", " ").trim();
        return t.length() <= 30 ? t : t.substring(0, 30) + "…";
    }

    /** 统一格式化。 */
    public static String format(LocalDateTime time) {
        return time == null ? null : time.format(OUT_FMT);
    }
}
