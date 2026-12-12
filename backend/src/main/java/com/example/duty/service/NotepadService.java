package com.example.duty.service;

import com.example.duty.common.AuthContext;
import com.example.duty.common.BizException;
import com.example.duty.entity.Notepad;
import com.example.duty.repo.NotepadRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 个人记事本读写（高频自动保存）。
 * <p>定位记录只用当前登录账号的 userId，不接受外部传入的 userId。
 * <p>不写 sys_log：自动保存频率高，写日志会把 sys_log 撑爆；只在首次建记录时记一条。
 */
@Service
public class NotepadService {

    /** 首次创建记录时的留痕动作名 */
    private static final String ACTION_CREATE = "NOTEPAD_CREATE";

    /** 导出文件名里的日期戳：记事本-yyyyMMdd.txt */
    private static final DateTimeFormatter FILE_DATE = DateTimeFormatter.BASIC_ISO_DATE;

    /** 导出成品：UTF-8 字节 + 中文名（ASCII 兜底名由 controller 给）。 */
    public record ExportFile(byte[] bytes, String fileName) {
    }

    private final NotepadRepository repo;
    private final LogService logService;

    public NotepadService(NotepadRepository repo, LogService logService) {
        this.repo = repo;
        this.logService = logService;
    }

    /** 读取当前账号的记事；没有记录时返回空内容 + null 时间（不报 404）。 */
    @Transactional(readOnly = true)
    public Map<String, Object> get(AuthContext.CurrentUser user) {
        Notepad row = repo.findByUserId(user.userId()).orElse(null);
        if (row == null) {
            return view("", null);
        }
        return view(row.getContent() == null ? "" : row.getContent(), row.getUpdatedAt());
    }

    /** upsert：不存在则新建，存在则整体覆盖。 */
    @Transactional
    public Map<String, Object> save(String content, AuthContext.CurrentUser user) {
        Long userId = user.userId();
        LocalDateTime now = LocalDateTime.now();

        // 仅用于判断「是否首次创建」，以便只留一条痕迹
        boolean existed = repo.existsByUserId(userId);
        repo.upsert(userId, content, now);

        if (!existed) {
            logService.write(user.userId(), user.username(), ACTION_CREATE, "notepad", "首次创建记事本");
        }
        return view(content, now);
    }

    /** 统一出参：{content, updatedAt}，updatedAt 按 yyyy-MM-dd HH:mm:ss 输出。 */
    private Map<String, Object> view(String content, LocalDateTime updatedAt) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("content", content);
        m.put("updatedAt", updatedAt == null ? null : updatedAt.format(DateParser.OUT_FMT));
        return m;
    }

    /**
     * 导出为 .txt：只导当前账号自己那条，UTF-8 无 BOM。
     * <p>内容为空（含全空白）按业务错误 400「记事本为空」处理，不产出 0 字节文件。
     */
    @Transactional(readOnly = true)
    public ExportFile export(AuthContext.CurrentUser user) {
        Notepad row = repo.findByUserId(user.userId()).orElse(null);
        String content = row == null || row.getContent() == null ? "" : row.getContent();
        if (content.isBlank()) {
            throw new BizException(BizException.BAD_REQUEST, "记事本为空");
        }
        String name = "记事本-" + LocalDate.now().format(FILE_DATE) + ".txt";
        // 记事本改存 HTML（加粗 / 底色 / 分割线），导出前转回纯文本
        return new ExportFile(htmlToText(content).getBytes(StandardCharsets.UTF_8), name);
    }
    /**
     * 极简 HTML→纯文本：只处理本系统记事本编辑器会产生的标签。
     * <p>&lt;br&gt; 与块级结束标签转成换行，&lt;hr&gt; 转成一条分隔线，其余标签剥离，
     * 常见实体还原。这样「导出 txt」拿到的仍是可读纯文本，不会出现 HTML 源码。
     */
    static String htmlToText(String html) {
        if (html == null) {
            return "";
        }
        if (html.indexOf('<') < 0) {
            return html;
        }
        String s = html;
        s = s.replaceAll("(?i)<br\\s*/?>", "\n");
        s = s.replaceAll("(?i)<hr\\s*/?>", "\n----------\n");
        s = s.replaceAll("(?i)</(div|p|li|h[1-6]|tr)>", "\n");
        s = s.replaceAll("<[^>]*>", "");
        s = s.replace("&nbsp;", " ")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&amp;", "&");
        return s.replaceAll("\n{3,}", "\n\n").trim();
    }
}
