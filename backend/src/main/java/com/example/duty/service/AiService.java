package com.example.duty.service;

import com.example.duty.entity.AiConfig;
import com.example.duty.repo.AiConfigRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AI 解析（契约第 5 节）：走 OpenAI 兼容协议；未启用/超时/不可解析 → 本地正则回退，接口仍返回 200。
 */
@Service
public class AiService {

    private static final Logger log = LoggerFactory.getLogger(AiService.class);

    private static final Set<String> CATEGORIES = Set.of("安全生产", "宣传文化", "物资保障", "其他");
    private static final int RAW_LIMIT = 2000;
    /** 节点与基准日最多相差的年数（§24.2 后端二次校验） */
    private static final int MAX_YEARS = 3;

    private final AiConfigRepository aiRepo;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public AiService(AiConfigRepository aiRepo) {
        this.aiRepo = aiRepo;
    }

    // ==================== 配置 ====================

    @Transactional
    public AiConfig config() {
        return aiRepo.findAll().stream().findFirst().orElseGet(() -> {
            AiConfig c = new AiConfig();
            c.setUpdatedAt(LocalDateTime.now());
            return aiRepo.save(c);
        });
    }

    @Transactional
    public AiConfig saveConfig(Map<String, Object> body) {
        AiConfig c = config();
        if (body != null) {
            if (body.containsKey("baseUrl") || body.containsKey("base_url")) {
                String v = str(body, "baseUrl", "base_url");
                c.setBaseUrl(v == null || v.isBlank() ? "http://127.0.0.1:11434" : v.trim());
            }
            if (body.containsKey("model")) {
                c.setModel(str(body, "model") == null ? "" : str(body, "model").trim());
            }
            if (body.containsKey("apiMode") || body.containsKey("api_mode")) {
                String mode = str(body, "apiMode", "api_mode");
                c.setApiMode(mode == null || mode.isBlank() ? "openai" : mode.trim());
            }
            if (body.containsKey("timeoutSec") || body.containsKey("timeout_sec")) {
                Integer t = integer(body, "timeoutSec", "timeout_sec");
                c.setTimeoutSec(t == null || t <= 0 ? 60 : Math.min(600, t));
            }
            if (body.containsKey("enabled")) {
                c.setEnabled(Boolean.TRUE.equals(bool(body, "enabled")));
            }
        }
        c.setUpdatedAt(LocalDateTime.now());
        return aiRepo.save(c);
    }

    // ==================== 通知解析 ====================

    /** POST /api/notices/ai-parse 的业务实现。任何异常都回退，绝不抛 500。 */
    public Map<String, Object> parseNotice(String content, String title, LocalDate baseDate) {
        // §24.2：只解析正文，标题/文件名里的日期（例如仅出现年份 2026）不属于时间节点
        String text = bodyOnly(content, title);
        LocalDate base = baseDate == null ? LocalDate.now() : baseDate;
        AiConfig cfg = config();
        if (!Boolean.TRUE.equals(cfg.getEnabled())) {
            return fallback(text, "AI 未启用（ai_config.enabled=0）", base);
        }
        if (cfg.getModel() == null || cfg.getModel().isBlank()) {
            return fallback(text, "AI 未配置模型（ai_config.model 为空）", base);
        }
        long start = System.currentTimeMillis();
        try {
            String raw = callModel(cfg, text, base);
            Map<String, Object> parsed = extractJson(raw);
            Map<String, Object> data = normalize(parsed, text, raw, base);
            // §31.2/§31.3：节点来源不再由 AI 说了算 —— 本地 DateParser 优先 + 虚构守卫
            applyNodeSource(data, text, base);
            data.put("source", "ai");
            data.put("raw", truncate(raw, RAW_LIMIT));
            log.info("AI 解析成功：标题「{}」分类 {} 节点 {} 个（丢弃 {} 个）联系人 {} 电话 {}，耗时 {} ms",
                    data.get("title"), data.get("category"),
                    ((List<?>) data.get("nodes")).size(), data.get("dropped"),
                    data.get("contact"), data.get("phone"), System.currentTimeMillis() - start);
            return data;
        } catch (Exception e) {
            log.warn("AI 解析失败，回退本地规则：{} - {}", e.getClass().getSimpleName(), e.getMessage());
            return fallback(text, "AI 调用失败：" + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : "：" + truncate(e.getMessage(), 300)), base);
        }
    }

    /**
     * 剥掉标题行（§24.2）：正文里若以标题开头就剪掉那一行，避免「2026年度…」被当成时间。
     * 标题与正文都为空时返回空串。
     */
    private static String bodyOnly(String content, String title) {
        String text = content == null ? "" : content;
        String t = title == null ? "" : title.trim();
        if (t.isEmpty()) {
            return text;
        }
        String trimmed = text.stripLeading();
        if (!trimmed.startsWith(t)) {
            return text;
        }
        int cut = trimmed.indexOf('\n');
        return cut < 0 ? "" : trimmed.substring(cut + 1);
    }

    /**
     * 节点来源裁定（增补 v2 §31.2 + §31.3）。
     *
     * <ol>
     *   <li><b>虚构守卫</b>：正文不含任何时间字眼 → 无论 AI 还是本地，节点一律丢弃（nodes=[]）</li>
     *   <li><b>本地优先</b>：{@link DateParser#parseAll} 能解析出 ≥1 个节点就整段替换 AI 节点，
     *       标签也取本地的 {@link DateParser.Parsed#label()}。模型对「本/下/上 + 星期」不可靠
     *       （实测「下周五」给 11-13、「本周三」给 11-18），而本地规则是确定性的</li>
     *   <li>本地一个都解析不出时，才采用 AI 的节点</li>
     * </ol>
     * 标题 / 分类 / 联系人 / 电话 仍沿用 AI 的（只替换节点来源）。
     */
    private void applyNodeSource(Map<String, Object> data, String text, LocalDate baseDate) {
        List<Map<String, Object>> aiNodes = nodesOf(data.get("nodes"));
        int dropped = intOf(data.get("dropped"));
        // §31.3 第一道：正文里连时间字眼都没有 → 全部丢弃
        if (!hasTimeWord(text)) {
            data.put("nodes", new ArrayList<Map<String, Object>>());
            data.put("dropped", dropped + aiNodes.size());
            data.put("nodesFrom", "none");
            log.info("正文无时间字眼，全部节点已丢弃（AI {} 个）", aiNodes.size());
            return;
        }
        List<Map<String, Object>> local = localNodes(text, baseDate);
        if (!local.isEmpty()) {
            data.put("nodes", local);
            data.put("dropped", dropped + aiNodes.size());
            data.put("nodesFrom", "local");
            log.info("本地规则解析出 {} 个节点，已替换 AI 的 {} 个", local.size(), aiNodes.size());
            return;
        }
        data.put("nodes", aiNodes);
        data.put("nodesFrom", aiNodes.isEmpty() ? "none" : "ai");
    }

    /**
     * 本地规则节点（§31.2 / §31.3）：按基准日解析，最多 10 个。
     * <p>{@code matchedText} 为空的候选（解析器连原文片段都对不上）一律丢弃，
     * 这是 §31.3 要求的「必须能对应原文」约束。
     */
    private List<Map<String, Object>> localNodes(String text, LocalDate baseDate) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (DateParser.Parsed p : DateParser.parseAll(text, baseDate)) {
            if (out.size() >= 10) {
                break;
            }
            if (p.matchedText() == null || p.matchedText().isBlank()) {
                continue;
            }
            if (rejectReason(p.time(), text, baseDate) != null) {
                continue;
            }
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("nodeTime", DateParser.format(p.time()));
            node.put("label", labelOf(p.label()));
            out.add(node);
        }
        return out;
    }

    private static List<Map<String, Object>> nodesOf(Object raw) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m) {
                    Map<String, Object> node = new LinkedHashMap<>();
                    m.forEach((k, v) -> node.put(String.valueOf(k), v));
                    out.add(node);
                }
            }
        }
        return out;
    }

    private static int intOf(Object raw) {
        return raw instanceof Number n ? n.intValue() : 0;
    }

    /** §31.3 时间字眼：阿拉伯数字，或中文时间词（今 明 后 本 下 上 这 周 星期 礼拜 月 号 日 …）。 */
    private static final Pattern P_TIME_WORD = Pattern.compile(
            "[今明后本下上这周星期礼拜月号日上午中午下午晚上早凌晨夜季年半]");

    private static boolean hasTimeWord(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        if (P_TIME_WORD.matcher(text).find()) {
            return true;
        }
        for (int i = 0; i < text.length(); i++) {
            if (Character.isDigit(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    /** POST /api/ai-config/test：真实发一次最小请求并回显耗时与模型名。 */
    public Map<String, Object> test() {
        AiConfig cfg = config();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("model", cfg.getModel());
        data.put("baseUrl", cfg.getBaseUrl());
        data.put("url", endpoint(cfg));
        if (cfg.getModel() == null || cfg.getModel().isBlank()) {
            data.put("ok", false);
            data.put("elapsedMs", 0);
            data.put("message", "未配置模型名，无法测试");
            return data;
        }
        long start = System.currentTimeMillis();
        try {
            String raw = callModelRaw(cfg, "请只回复 JSON：{\"ok\":true}", 16, LocalDate.now());
            long elapsed = System.currentTimeMillis() - start;
            data.put("ok", true);
            data.put("elapsedMs", elapsed);
            data.put("message", "连通成功");
            data.put("raw", truncate(raw, 300));
            log.info("AI 连通性测试成功：{} 耗时 {} ms", cfg.getModel(), elapsed);
        } catch (Exception e) {
            long elapsed = System.currentTimeMillis() - start;
            data.put("ok", false);
            data.put("elapsedMs", elapsed);
            data.put("message", "连通失败：" + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : "：" + truncate(e.getMessage(), 300)));
            log.warn("AI 连通性测试失败：{}", e.getMessage());
        }
        return data;
    }

    // ==================== 模型调用 ====================

    private String callModel(AiConfig cfg, String content, LocalDate baseDate) throws Exception {
        return callModelRaw(cfg, content, 1024, baseDate);
    }

    private String callModelRaw(AiConfig cfg, String userContent, int maxTokens, LocalDate baseDate)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", cfg.getModel());
        body.put("temperature", 0.1);
        body.put("stream", false);
        // 关思考：契约要求 body 含 think:false（Ollama 的 /v1 会忽略该字段）；
        // 实测 /v1 上真正生效的是 reasoning_effort=none，否则思考会吃掉全部 token、content 为空。
        body.put("think", Boolean.FALSE);
        body.put("reasoning_effort", "none");
        body.put("max_tokens", maxTokens);
        body.put("response_format", Map.of("type", "json_object"));
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", systemPrompt(baseDate)));
        messages.add(Map.of("role", "user", "content", userContent));
        body.put("messages", messages);

        String json = mapper.writeValueAsString(body);
        int timeout = cfg.getTimeoutSec() == null || cfg.getTimeoutSec() <= 0 ? 60 : cfg.getTimeoutSec();
        HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint(cfg)))
                .timeout(Duration.ofSeconds(timeout))
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() / 100 != 2) {
            throw new IllegalStateException("HTTP " + response.statusCode() + " " + truncate(response.body(), 200));
        }
        return extractContent(response.body());
    }

    /**
     * 系统提示词（§24.2 / §24.3）：基准日期显式告知，标题里的日期不算时间节点，
     * 纯年份与模糊表述不产出，联系人/电话一并抽取。
     */
    private String systemPrompt(LocalDate baseDate) {
        LocalDate base = baseDate == null ? LocalDate.now() : baseDate;
        return "你是单位值班通知解析器。只输出一个 JSON 对象，不要输出解释文字，不要 markdown 代码块。\n"
                + "输出字段固定为：\n"
                + "{\"title\":\"20字以内简要标题\",\"category\":\"安全生产|宣传文化|物资保障|其他\","
                + "\"nodes\":[{\"date\":\"yyyy-MM-dd\",\"time\":\"HH:mm\",\"label\":\"节点说明\"}],"
                + "\"contact\":\"联系人姓名\",\"phone\":\"联系方式\"}\n"
                + "规则：\n"
                + "1) category 必须从 安全生产、宣传文化、物资保障、其他 中四选一。\n"
                + "2) nodes 是正文里的时间节点，按时间升序；date 用 yyyy-MM-dd；time 用 HH:mm，"
                + "没有明确时刻就填 23:59。\n"
                + "3) 基准日期是 " + base + "（" + weekName(base.getDayOfWeek()) + "）。"
                + "所有相对表达都以基准日期推算，不能按系统当前日期：今天=基准日期，明天=基准日期+1 天，"
                + "后天=基准日期+2 天；「周五」「本周五」=基准日期所在那一周的周五（若基准日期已是周六/周日，"
                + "取下一周周五），「下周X」=下一周的周X；月底=基准月最后一天，月初=最近一个月的 1 日，"
                + "下个月=下一个月的 1 日。\n"
                + "4) 你收到的只是通知正文。文档标题/文件名里的日期（例如仅出现年份 2026）不属于时间节点，"
                + "绝不可因此输出 " + base.getYear() + "-01-01 之类的日期。\n"
                + "5) 只有年份（2026、2026年）而没有月日或相对表达的，不构成时间节点，不要输出。\n"
                + "6) 模糊表述（近期、近日、择日、择期、另行通知、另行安排、适时、待定、抓紧、尽快）"
                + "不产出时间节点，不要编造日期。\n"
                + "7) 找不到任何有明确依据的时间节点时 nodes 返回空数组 []。\n"
                + "8) contact / phone：从正文末尾「联系人：张三 电话：13800138000」这类句子抽取；"
                + "抽不到就填空串，不要编造。\n"
                + "9) title 不超过 20 个汉字。";
    }

    private static String weekName(DayOfWeek dow) {
        return switch (dow) {
            case MONDAY -> "周一";
            case TUESDAY -> "周二";
            case WEDNESDAY -> "周三";
            case THURSDAY -> "周四";
            case FRIDAY -> "周五";
            case SATURDAY -> "周六";
            case SUNDAY -> "周日";
        };
    }

    private String endpoint(AiConfig cfg) {
        String base = cfg.getBaseUrl() == null || cfg.getBaseUrl().isBlank()
                ? "http://127.0.0.1:11434" : cfg.getBaseUrl().trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        if (base.endsWith("/v1")) {
            return base + "/chat/completions";
        }
        return base + "/v1/chat/completions";
    }

    @SuppressWarnings("unchecked")
    private String extractContent(String responseBody) {
        Map<String, Object> root = mapper.readValue(responseBody, Map.class);
        Object choices = root.get("choices");
        if (choices instanceof List<?> list && !list.isEmpty()) {
            Object first = list.get(0);
            if (first instanceof Map<?, ?> m) {
                Object message = m.get("message");
                if (message instanceof Map<?, ?> msg) {
                    Object c = msg.get("content");
                    if (c != null && !String.valueOf(c).isBlank()) {
                        return String.valueOf(c);
                    }
                }
                Object text = m.get("text");
                if (text != null && !String.valueOf(text).isBlank()) {
                    return String.valueOf(text);
                }
            }
        }
        throw new IllegalStateException("模型返回体缺少 choices[0].message.content"
                + "（若模型把 token 全用在思考上，content 会为空，可调大 timeout_sec 或换非思考模型）");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> extractJson(String raw) {
        String s = raw == null ? "" : raw.trim();
        // 去掉 ```json 代码块围栏
        s = s.replaceAll("^```[a-zA-Z]*\\s*", "").replaceAll("\\s*```$", "");
        int start = s.indexOf('{');
        int end = s.lastIndexOf('}');
        if (start >= 0 && end > start) {
            s = s.substring(start, end + 1);
        }
        return mapper.readValue(s, Map.class);
    }

    // ==================== 结果规整 ====================

    private Map<String, Object> normalize(Map<String, Object> parsed, String fallbackText, String raw,
                                          LocalDate baseDate) {
        Map<String, Object> data = new LinkedHashMap<>();

        String title = str(parsed, "title");
        if (title == null || title.isBlank()) {
            title = firstSentence(fallbackText);
        }
        title = title.replaceAll("\\s+", " ").trim();
        if (title.length() > 200) {
            title = title.substring(0, 200);
        }
        data.put("title", title);

        String category = normalizeCategory(str(parsed, "category"));
        if (category == null) {
            category = guessCategory(fallbackText);
        }
        data.put("category", category);

        List<Map<String, Object>> nodes = new ArrayList<>();
        int dropped = 0;
        Object rawNodes = parsed.get("nodes");
        if (rawNodes instanceof List<?> list) {
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> m)) {
                    continue;
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> nm = (Map<String, Object>) m;
                LocalDateTime time = combineDate(str(nm, "date", "nodeTime", "node_time"),
                        str(nm, "time", "hour"), baseDate);
                String reject = time == null ? "时间无法解析" : rejectReason(time, fallbackText, baseDate);
                if (reject != null) {
                    log.info("丢弃 AI 节点 {}：{}", time, reject);
                    dropped++;
                    continue;
                }
                Map<String, Object> node = new LinkedHashMap<>();
                node.put("nodeTime", DateParser.format(time));
                node.put("label", labelOf(str(nm, "label", "name", "text")));
                nodes.add(node);
            }
        }
        // 去重 + 升序
        nodes.sort(Comparator.comparing(x -> String.valueOf(x.get("nodeTime"))));
        List<Map<String, Object>> dedup = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Map<String, Object> n : nodes) {
            if (seen.add(String.valueOf(n.get("nodeTime")))) {
                dedup.add(n);
            }
        }
        data.put("nodes", dedup);
        data.put("dropped", dropped);
        putContact(data, fallbackText, str(parsed, "contact", "联系人"), str(parsed, "phone", "tel", "电话"));
        return data;
    }

    /**
     * 后端二次校验（§24.2 第 6 条）：AI 返回的节点逐个检查，命中任一规则即丢弃并计入 dropped。
     *
     * @return 丢弃原因；null 表示可以保留
     */
    private String rejectReason(LocalDateTime time, String text, LocalDate baseDate) {
        LocalDate base = baseDate == null ? LocalDate.now() : baseDate;
        LocalDate day = time.toLocalDate();
        // 1) 只有年份没有月日 —— 等价于 1 月 1 日，且正文里没有任何 1 月 1 日依据
        if (day.getMonthValue() == 1 && day.getDayOfMonth() == 1 && !mentionsNewYear(text)) {
            return "只有年份没有月日（等价 1 月 1 日）";
        }
        // 2) 明显算错才丢：早于基准日 30 天以上（典型的把「明天」算成 1 月 1 日）。
        //    放宽到 30 天是为了让「上周三」「上个月」这类合法过去时间不被误杀。
        if (day.isBefore(base.minusDays(30))) {
            return "早于基准日 " + base + " 前 30 天";
        }
        // 3) 与基准日相差超过 3 年
        if (Math.abs(ChronoUnit.YEARS.between(base, day)) > MAX_YEARS) {
            return "与基准日相差超过 " + MAX_YEARS + " 年";
        }
        return null;
    }

    /** 正文里是否真的出现元旦/1 月 1 日之类依据（用于放行真正的 1 月 1 日节点）。 */
    private static boolean mentionsNewYear(String text) {
        if (text == null) {
            return false;
        }
        return text.contains("元旦") || text.contains("1月1日") || text.contains("01月01日")
                || text.contains("1.1") || text.contains("01-01") || text.contains("1-1");
    }

    /** 把模型给的 date + time 合成时间点；相对表达按基准日推算（§24.2）。 */
    private LocalDateTime combineDate(String date, String time, LocalDate baseDate) {
        if (date == null || date.isBlank()) {
            return null;
        }
        String d = date.trim();
        String t = time == null ? "" : time.trim();
        String merged = t.isEmpty() ? d : d + " " + t;
        DateParser.Parsed p = DateParser.tryParse(merged, baseDate);
        if (p == null && !t.isEmpty()) {
            p = DateParser.tryParse(d, baseDate);
        }
        return p == null ? null : p.time();
    }

    // ==================== 联系人 / 联系方式（§24.3） ====================

    private static final Pattern P_CONTACT = Pattern.compile("联系人[:：]?\\s*([\\u4e00-\\u9fa5]{2,4})");
    private static final Pattern P_MOBILE = Pattern.compile("(?<![\\d-])1[3-9]\\d{9}(?![\\d-])");
    private static final Pattern P_LANDLINE = Pattern.compile("(?<![\\d-])0\\d{2,3}-?\\d{7,8}(?![\\d-])");
    private static final Pattern P_SHORT = Pattern.compile("(?<![\\d-])\\d{5,8}(?![\\d-])");
    /** 短号只在前面确实出现「电话/联系方式」时才敢采用 */
    private static final Pattern P_PHONE_HINT = Pattern.compile("电话|联系方式|手机|号码|联系电话");
    private static final String[] NAME_SUFFIX = {"先生", "女士", "同志", "主任", "处长", "科长", "专员", "助理"};

    /**
     * 写回 contact / phone（§24.3）：优先用 AI 抽到的，AI 没抽到再用正则兜底。
     * 后端只返回字段、不写备注，拼接交给前端。
     */
    private void putContact(Map<String, Object> data, String text, String aiContact, String aiPhone) {
        Contact c = extractContact(text);
        String contact = cleanName(aiContact);
        if (contact == null) {
            contact = c.name();
        }
        String phone = cleanPhone(aiPhone);
        if (phone == null) {
            phone = c.phone();
        }
        data.put("contact", contact == null ? "" : contact);
        data.put("phone", phone == null ? "" : phone);
    }

    /** 正则兜底抽取「联系人：张三 电话：13800138000」。 */
    private static Contact extractContact(String text) {
        if (text == null || text.isBlank()) {
            return new Contact(null, null);
        }
        String name = null;
        Matcher m = P_CONTACT.matcher(text);
        if (m.find()) {
            name = cleanName(m.group(1));
        }
        String phone = null;
        Matcher mm = P_MOBILE.matcher(text);
        if (mm.find()) {
            phone = mm.group();
        } else {
            Matcher ml = P_LANDLINE.matcher(text);
            if (ml.find()) {
                phone = ml.group();
            } else {
                // 短号：只在「电话/联系方式」后面那一小段里找，避免把日期、编号当号码
                Matcher hint = P_PHONE_HINT.matcher(text);
                while (hint.find() && phone == null) {
                    int from = hint.end();
                    String seg = text.substring(from, Math.min(text.length(), from + 24));
                    Matcher ms = P_SHORT.matcher(seg);
                    if (ms.find()) {
                        phone = ms.group();
                    }
                }
            }
        }
        return new Contact(name, phone);
    }

    /** 姓名清洗：去掉空白、标点与「先生/主任」这类职务后缀。 */
    private static String cleanName(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.replaceAll("[\\s:：,，。.、]", "");
        for (String suffix : NAME_SUFFIX) {
            if (s.endsWith(suffix) && s.length() > suffix.length()) {
                s = s.substring(0, s.length() - suffix.length());
            }
        }
        return s.length() >= 2 ? s : null;
    }

    /** 号码清洗：只留数字与连字符。 */
    private static String cleanPhone(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.replaceAll("[^0-9-]", "");
        return s.length() >= 5 ? s : null;
    }

    private record Contact(String name, String phone) {
    }

    private String labelOf(String label) {
        if (label == null || label.isBlank()) {
            return "时间节点";
        }
        String s = label.replaceAll("\\s+", " ").trim();
        return s.length() > 100 ? s.substring(0, 100) : s;
    }

    /** 回退：本地正则规则（关键词分类 + DateParser 抽时间 + 首句作标题），基准日与 AI 一致。 */
    private Map<String, Object> fallback(String content, String reason, LocalDate baseDate) {
        LocalDate base = baseDate == null ? LocalDate.now() : baseDate;
        Map<String, Object> data = new LinkedHashMap<>();
        String title = firstSentence(content);
        data.put("title", title);
        data.put("category", guessCategory(content));

        List<Map<String, Object>> nodes = new ArrayList<>();
        int dropped = 0;
        // §31.3：正文无时间字眼 → 一个节点都不产出（本地规则同样受守卫约束）
        boolean guarded = hasTimeWord(content);
        List<DateParser.Parsed> parsed = DateParser.parseAll(content, base);
        for (DateParser.Parsed p : parsed) {
            if (nodes.size() >= 10) {
                break;
            }
            if (!guarded || p.matchedText() == null || p.matchedText().isBlank()
                    || rejectReason(p.time(), content, base) != null) {
                dropped++;
                continue;
            }
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("nodeTime", DateParser.format(p.time()));
            node.put("label", labelOf(p.label()));
            nodes.add(node);
        }
        data.put("nodes", nodes);
        data.put("dropped", dropped);
        putContact(data, content, null, null);
        data.put("source", "fallback");
        data.put("raw", truncate(reason, RAW_LIMIT));
        log.info("AI 解析回退本地规则：原因={} 基准日={} 抽出节点 {} 个（丢弃 {} 个）",
                reason, base, nodes.size(), dropped);
        return data;
    }

    private String normalizeCategory(String category) {
        if (category == null || category.isBlank()) {
            return null;
        }
        String c = category.trim();
        for (String cand : CATEGORIES) {
            if (c.contains(cand)) {
                return cand;
            }
        }
        if (c.contains("安全生产") || c.contains("训练") || c.contains("演练") || c.contains("应急")) {
            return "安全生产";
        }
        if (c.contains("思想") || c.contains("党政") || c.contains("组织")) {
            return "宣传文化";
        }
        if (c.contains("保障") || c.contains("物资") || c.contains("油料")) {
            return "物资保障";
        }
        return null;
    }

    /** 关键词映射分类（回退用）。 */
    private String guessCategory(String content) {
        String t = content == null ? "" : content;
        int military = score(t, "安全生产", "训练", "演练", "应急", "演练", "实操", "器材", "器材",
                "巡检", "值班", "巡查", "方案", "应急响应", "应急集合");
        int political = score(t, "宣传文化", "思想", "党建", "党委", "党支部", "思想", "教育",
                "宣传", "团队活动", "谈心", "表彰", "典型");
        int logistics = score(t, "物资保障", "物资", "油料", "装备", "伙食", "补给", "车辆",
                "装备", "维修", "保障", "医疗", "医疗", "中心房");
        if (military == 0 && political == 0 && logistics == 0) {
            return "其他";
        }
        if (military >= political && military >= logistics) {
            return "安全生产";
        }
        return political >= logistics ? "宣传文化" : "物资保障";
    }

    private static int score(String text, String... keywords) {
        int n = 0;
        for (String k : keywords) {
            int idx = 0;
            while ((idx = text.indexOf(k, idx)) >= 0) {
                n++;
                idx += k.length();
            }
        }
        return n;
    }

    private static String firstSentence(String content) {
        String t = content == null ? "" : content.replaceAll("\\s+", " ").trim();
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

    // ==================== 小工具 ====================

    private static String str(Map<String, Object> map, String... keys) {
        if (map == null) {
            return null;
        }
        for (String k : keys) {
            Object v = map.get(k);
            if (v != null) {
                return String.valueOf(v);
            }
        }
        return null;
    }

    private static Boolean bool(Map<String, Object> map, String key) {
        Object v = map.get(key);
        if (v == null) {
            return null;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        String s = String.valueOf(v).trim().toLowerCase();
        return "1".equals(s) || "true".equals(s) || "yes".equals(s);
    }

    private static Integer integer(Map<String, Object> map, String... keys) {
        for (String k : keys) {
            Object v = map.get(k);
            if (v instanceof Number n) {
                return n.intValue();
            }
            if (v != null) {
                try {
                    return Integer.parseInt(String.valueOf(v).trim());
                } catch (NumberFormatException ignored) {
                    // 忽略
                }
            }
        }
        return null;
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
