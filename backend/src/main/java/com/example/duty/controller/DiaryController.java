package com.example.duty.controller;

import com.example.duty.common.ApiResult;
import com.example.duty.common.AuthContext;
import com.example.duty.common.BizException;
import com.example.duty.service.DiaryService;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * 值班日记导出（增补 v2 §22）：GET /api/diary/export → .docx 二进制流。
 *
 * <p><b>仅 role=HQ</b>：管理员与部门一律 {code:403}（HTTP 200 由统一结构承载）。
 * 注意不能用 {@code AuthContext.requireCamp()}——它把 ADMIN 也算作中心。
 */
@RestController
@RequestMapping("/api/diary")
public class DiaryController {

    private static final Logger log = LoggerFactory.getLogger(DiaryController.class);

    private static final String ROLE_HQ = "HQ";
    private static final DateTimeFormatter FILE_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final String DOCX_MIME =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    private final DiaryService diaryService;

    public DiaryController(DiaryService diaryService) {
        this.diaryService = diaryService;
    }

    /**
     * 今日统计（增补 v2 §28.4）：{@code GET /api/diary/summary?date=yyyy-MM-dd}。
     * <p>date 缺省=今天。统计只算当前账号可见范围（scope + 接收单位），与列表口径一致。
     */
    @GetMapping("/summary")
    public Map<String, Object> summary(@RequestParam(value = "date", required = false) String date) {
        return ApiResult.ok(diaryService.summary(parseDate(date)));
    }

    private static LocalDate parseDate(String raw) {
        if (raw == null || raw.isBlank()) {
            return LocalDate.now();
        }
        String s = raw.trim();
        if (s.length() > 10) {
            s = s.substring(0, 10);
        }
        try {
            return LocalDate.parse(s.replace('/', '-').replace('.', '-'));
        } catch (RuntimeException e) {
            throw new BizException(BizException.BAD_REQUEST, "日期格式应为 yyyy-MM-dd，实际为：" + raw);
        }
    }

    @GetMapping("/export")
    public void export(HttpServletResponse resp) throws IOException {        AuthContext.CurrentUser u = AuthContext.require();
        if (!ROLE_HQ.equals(u.role())) {
            throw new BizException(BizException.FORBIDDEN, "仅中心级值班员可导出值班日记");
        }
        byte[] bytes = diaryService.buildDocx();
        String stamp = LocalDate.now().format(FILE_DATE);
        String cnName = "值班日记-" + stamp + ".docx";
        resp.setContentType(DOCX_MIME);
        resp.setHeader("Content-Disposition", disposition("duty-diary-" + stamp + ".docx", cnName));
        resp.setHeader("Cache-Control", "no-store");
        resp.setContentLength(bytes.length);
        resp.getOutputStream().write(bytes);
        resp.flushBuffer();
        log.info("导出值班日记：{} 字节（{}）", bytes.length, cnName);
    }

    /**
     * attachment + ASCII 兜底名 + {@code filename*=UTF-8''} 百分号编码中文名（RFC 6266）。
     *
     * <p>注意：**不能**把中文直接写进 {@code filename=}。HTTP 头只能是 ISO-8859-1/ASCII，
     * 实测 Tomcat 11 会把含非 ISO-8859-1 字符的整个 Content-Disposition 头**整条丢弃**
     * （curl -D 里该头消失、浏览器拿不到任何文件名）。故按 RFC 6266 走 filename*，
     * 与 /api/export 的既有写法保持一致；现代浏览器优先取 filename*，
     * 落地文件名仍是「值班日记-yyyyMMdd.docx」。
     */
    private static String disposition(String asciiName, String cnName) {
        String encoded = URLEncoder.encode(cnName, StandardCharsets.UTF_8).replace("+", "%20");
        return "attachment; filename=\"" + asciiName + "\"; filename*=UTF-8''" + encoded;
    }
}
