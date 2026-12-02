package com.example.duty.controller;

import com.example.duty.common.ApiResult;
import com.example.duty.common.AuthContext;
import com.example.duty.common.BizException;
import com.example.duty.common.DownloadTicketStore;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 崩溃后手：数据表格导出（增补 v2 §10.1）。
 *
 * <p>仅 role=ADMIN。表名写死白名单枚举，SQL 只由白名单常量拼装，绝不接受任意表名。
 * CSV 规范：UTF-8 + BOM、CRLF、中文表头、含 , " 换行的字段加双引号且内部 " 转义为 ""。
 */
@RestController
@RequestMapping("/api/export")
public class ExportController {

    private static final Logger log = LoggerFactory.getLogger(ExportController.class);

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    /** UTF-8 BOM：Excel 双击打开不乱码的前提。 */
    private static final String BOM = "\uFEFF";
    private static final String CRLF = "\r\n";
    /** sys_user.password 输出固定掩码，BCrypt 哈希绝不出库。 */
    private static final String PASSWORD_MASK = "******";

    private final EntityManager em;
    private final DownloadTicketStore ticketStore;

    public ExportController(EntityManager em, DownloadTicketStore ticketStore) {
        this.em = em;
        this.ticketStore = ticketStore;
    }

    /**
     * 白名单表定义。
     *
     * @param squashNewlines 写入单元格时是否把换行转成空格（notice.content 需要）
     */
    private record TableSpec(String name, String label, List<String> headers, String selectSql,
                             boolean squashNewlines) {
    }

    /** 8 张表，顺序即导出顺序；name 是唯一合法入参，别处不可新增。 */
    private static final List<TableSpec> TABLES = List.of(
            new TableSpec("org", "组织",
                    List.of("ID", "组织名称", "层级", "上级ID", "排序", "创建时间"),
                    "select id, name, "
                            + "case `level` when 2 then '中心' when 3 then '部门' else concat('未知(', `level`, ')') end, "
                            + "parent_id, sort_no, "
                            + "date_format(created_at, '%Y-%m-%d %H:%i:%s') "
                            + "from org order by id",
                    false),
            new TableSpec("sys_user", "账号",
                    List.of("ID", "账号", "密码", "姓名", "角色", "单位ID", "是否启用", "创建时间"),
                    // 第 3 列用常量掩码，BCrypt 哈希从不进入结果集
                    "select id, username, '" + PASSWORD_MASK + "', display_name, role, org_id, "
                            + "case when enabled+0 = 1 then '是' else '否' end, "
                            + "date_format(created_at, '%Y-%m-%d %H:%i:%s') "
                            + "from sys_user order by id",
                    false),
            new TableSpec("notice", "通知",
                    List.of("ID", "标题", "通知内容", "分类", "备注", "归类", "归类细分", "上次归类",
                            "归类变化提示", "录入人ID", "录入时间", "更新时间", "是否已完成",
                            "完成时间", "完成人ID"),
                    // content(LONGTEXT) 保留原样取出，换行在写单元格时压成空格
                    "select id, title, content, category, note, work_type, work_type_sub, prev_work_type, "
                            + "case when work_type_changed+0 = 1 then '是' else '否' end, "
                            + "creator_id, "
                            + "date_format(created_at, '%Y-%m-%d %H:%i:%s'), "
                            + "date_format(updated_at, '%Y-%m-%d %H:%i:%s'), "
                            + "case when complete+0 = 1 then '是' else '否' end, "
                            + "date_format(completed_at, '%Y-%m-%d %H:%i:%s'), "
                            + "completed_by "
                            // 增补 v2 §18.3：回收站里的通知不进导出
                            + "from notice where coalesce(deleted, 0) = 0 and (scope is null or scope <> 'PRIVATE') order by id",
                    true),
            new TableSpec("notice_node", "时间节点",
                    List.of("ID", "通知ID", "时间节点", "节点名称", "顺序", "是否完成", "完成时间", "完成人ID"),
                    "select id, notice_id, "
                            + "date_format(node_time, '%Y-%m-%d %H:%i:%s'), "
                            + "`label`, seq, "
                            + "case when done+0 = 1 then '是' else '否' end, "
                            + "date_format(done_at, '%Y-%m-%d %H:%i:%s'), "
                            + "done_by "
                            + "from notice_node where notice_id in "
                            + "(select id from notice where coalesce(deleted, 0) = 0 and (scope is null or scope <> 'PRIVATE')) "
                            + "order by notice_id, seq, id",
                    false),
            new TableSpec("notice_recipient", "接收状态",
                    List.of("ID", "通知ID", "单位ID", "状态", "查看时间", "受理时间", "完成时间",
                            "提醒标记", "提醒时间"),
                    "select id, notice_id, org_id, status, "
                            + "date_format(viewed_at, '%Y-%m-%d %H:%i:%s'), "
                            + "date_format(accepted_at, '%Y-%m-%d %H:%i:%s'), "
                            + "date_format(completed_at, '%Y-%m-%d %H:%i:%s'), "
                            + "case when remind_flag+0 = 1 then '是' else '否' end, "
                            + "date_format(reminded_at, '%Y-%m-%d %H:%i:%s') "
                            + "from notice_recipient where notice_id in "
                            + "(select id from notice where coalesce(deleted, 0) = 0 and (scope is null or scope <> 'PRIVATE')) "
                            + "order by notice_id, org_id, id",
                    false),
            new TableSpec("ai_config", "AI配置",
                    List.of("ID", "接口地址", "模型名", "接口协议", "超时(秒)", "是否启用", "更新时间"),
                    "select id, base_url, model, api_mode, timeout_sec, "
                            + "case when enabled+0 = 1 then '是' else '否' end, "
                            + "date_format(updated_at, '%Y-%m-%d %H:%i:%s') "
                            + "from ai_config order by id",
                    false),
            new TableSpec("backup_record", "备份记录",
                    List.of("ID", "备份类型", "文件路径", "大小(字节)", "开始时间", "结束时间", "状态", "说明"),
                    "select id, backup_type, file_path, size_bytes, "
                            + "date_format(started_at, '%Y-%m-%d %H:%i:%s'), "
                            + "date_format(finished_at, '%Y-%m-%d %H:%i:%s'), "
                            + "status, message "
                            + "from backup_record order by id",
                    false),
            new TableSpec("sys_log", "操作日志",
                    List.of("ID", "用户ID", "账号", "操作", "对象", "详情", "时间"),
                    "select id, user_id, username, action, target, detail, "
                            + "date_format(created_at, '%Y-%m-%d %H:%i:%s') "
                            + "from sys_log order by id",
                    false)
    );

    // ==================== 接口 ====================

    /** 可导出表清单：[{name,label,rows}]。 */
    @GetMapping("/tables")
    public Map<String, Object> tables() {
        AuthContext.requireAdmin();
        List<Map<String, Object>> out = new ArrayList<>();
        for (TableSpec spec : TABLES) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", spec.name());
            m.put("label", spec.label());
            m.put("rows", countRows(spec));
            out.add(m);
        }
        return ApiResult.ok(out);
    }

    /**
     * 签发一次性下载票据（仅 ADMIN）。
     *
     * <p>用途：浏览器原生下载 / 下载管理器（IDM、迅雷）接管下载时带不了 Authorization 头，
     * 前端先换一张票据，再用 `?ticket=` 走原生下载。票据一次性、120 秒过期。
     */
    @PostMapping("/ticket")
    public Map<String, Object> ticket() {
        AuthContext.CurrentUser u = AuthContext.requireAdmin();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ticket", ticketStore.issue(u.userId()));
        m.put("expiresInSec", DownloadTicketStore.TTL_MS / 1000);
        return ApiResult.ok(m);
    }

    /** 单表 CSV 下载。name 必须在白名单内，否则 400。 */
    @GetMapping("/table")
    public void table(@RequestParam("name") String name, HttpServletResponse resp) throws IOException {
        AuthContext.requireAdmin();
        TableSpec spec = lookup(name);
        String ts = LocalDateTime.now().format(TS);
        writeCsv(resp, spec.label() + "-" + ts + ".csv", spec.name() + "-" + ts + ".csv", csvOf(spec));
        log.info("导出单表 CSV：{}（{} 行）", spec.name(), countRows(spec));
    }

    /** ZIP 下载，内含 8 个 CSV。 */
    @GetMapping("/all.zip")
    public void allZip(HttpServletResponse resp) throws IOException {
        AuthContext.requireAdmin();
        writeZip(resp);
    }

    /**
     * 同上的别名，路径里不带 .zip。
     *
     * <p>IDM / 迅雷一类下载管理器的浏览器插件会按 URL 后缀拦截 .zip 请求（实测本机 IDM
     * 直接返回 204 并吞掉响应体），导致兜底页用 fetch 取不到字节。兜底页优先走这个别名；
     * 契约要求的 /all.zip 保持不变。
     */
    @GetMapping("/all")
    public void allAlias(HttpServletResponse resp) throws IOException {
        AuthContext.requireAdmin();
        writeZip(resp);
    }

    private void writeZip(HttpServletResponse resp) throws IOException {
        String ts = LocalDateTime.now().format(TS);
        ByteArrayOutputStream baos = new ByteArrayOutputStream(1 << 16);
        try (ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            for (TableSpec spec : TABLES) {
                String csv;
                try {
                    csv = csvOf(spec);
                } catch (RuntimeException e) {
                    // 单表失败不拖垮整包：写一份带错误说明的 CSV，ZIP 里始终是 8 个文件
                    log.warn("导出表 {} 失败：{}", spec.name(), e.getMessage());
                    csv = BOM + "导出失败" + CRLF + csvField(spec.label() + " 导出失败：" + e.getMessage()) + CRLF;
                }
                ZipEntry entry = new ZipEntry(spec.label() + "-" + ts + ".csv");
                zos.putNextEntry(entry);
                zos.write(csv.getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
        byte[] bytes = baos.toByteArray();
        // 用 octet-stream 而非 application/zip：避免下载管理器按 MIME 抢先接管
        resp.setContentType("application/octet-stream");
        resp.setHeader("Content-Disposition", disposition("duty-export-" + ts + ".zip",
                "值班数据导出-" + ts + ".zip"));
        resp.setHeader("Cache-Control", "no-store");
        resp.setContentLength(bytes.length);
        resp.getOutputStream().write(bytes);
        resp.flushBuffer();
        log.info("导出全部表 ZIP：{} 字节，{} 个 CSV", bytes.length, TABLES.size());
    }

    // ==================== CSV 生成 ====================

    private TableSpec lookup(String name) {
        String key = name == null ? "" : name.trim();
        for (TableSpec spec : TABLES) {
            if (spec.name().equals(key)) {
                return spec;
            }
        }
        throw new BizException(BizException.BAD_REQUEST,
                "不支持的表：" + name + "（可选：" + TABLES.stream().map(TableSpec::name).toList() + "）");
    }

    private long countRows(TableSpec spec) {
        Query q = em.createNativeQuery("select count(*) from " + spec.name());
        return ((Number) q.getSingleResult()).longValue();
    }

    private String csvOf(TableSpec spec) {
        StringBuilder sb = new StringBuilder(BOM);
        for (int i = 0; i < spec.headers().size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(csvField(spec.headers().get(i)));
        }
        sb.append(CRLF);

        Query query = em.createNativeQuery(spec.selectSql());
        @SuppressWarnings("unchecked")
        List<Object> rows = query.getResultList();
        for (Object row : rows) {
            Object[] cells = row instanceof Object[] arr ? arr : new Object[]{row};
            for (int i = 0; i < cells.length; i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append(csvField(cellText(cells[i], spec.squashNewlines())));
            }
            sb.append(CRLF);
        }
        return sb.toString();
    }

    /** 单元格取值：null → 空串；换行按需压成空格（notice.content）。 */
    private static String cellText(Object v, boolean squashNewlines) {
        if (v == null) {
            return "";
        }
        String s;
        if (v instanceof BigDecimal bd) {
            s = bd.stripTrailingZeros().toPlainString();
        } else if (v instanceof byte[] bytes) {
            s = "0x" + java.util.HexFormat.of().formatHex(bytes);
        } else {
            s = String.valueOf(v);
        }
        if (squashNewlines) {
            s = s.replaceAll("[\\r\\n]+", " ");
        }
        return s;
    }

    /** 含 , " CR LF 的字段加双引号，内部 " 转义为 ""。 */
    private static String csvField(String v) {
        if (v == null || v.isEmpty()) {
            return "";
        }
        boolean needQuote = v.indexOf(',') >= 0 || v.indexOf('"') >= 0
                || v.indexOf('\n') >= 0 || v.indexOf('\r') >= 0;
        if (!needQuote) {
            return v;
        }
        return "\"" + v.replace("\"", "\"\"") + "\"";
    }

    // ==================== 响应写出 ====================

    private void writeCsv(HttpServletResponse resp, String cnName, String asciiName, String csv)
            throws IOException {
        byte[] bytes = csv.getBytes(StandardCharsets.UTF_8);
        resp.setContentType("text/csv; charset=UTF-8");
        resp.setHeader("Content-Disposition", disposition(asciiName, cnName));
        resp.setHeader("Cache-Control", "no-store");
        resp.setContentLength(bytes.length);
        resp.getOutputStream().write(bytes);
        resp.flushBuffer();
    }

    /** attachment + ASCII 兜底名 + filename*=UTF-8'' 中文名。 */
    private static String disposition(String asciiName, String cnName) {
        String encoded = URLEncoder.encode(cnName, StandardCharsets.UTF_8).replace("+", "%20");
        return "attachment; filename=\"" + asciiName + "\"; filename*=UTF-8''" + encoded;
    }
}
