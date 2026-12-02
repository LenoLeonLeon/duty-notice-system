package com.example.duty.controller;

import com.example.duty.common.ApiResult;
import com.example.duty.common.AuthContext;
import com.example.duty.common.BizException;
import com.example.duty.service.NotepadService;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * 个人记事本：主界面右侧临时记事，每次打字自动保存。
 * <p>任何角色（ADMIN / HQ / DEPT）都能用，且只能读写自己那条。
 */
@RestController
@RequestMapping("/api/notepad")
public class NotepadController {

    private static final Logger log = LoggerFactory.getLogger(NotepadController.class);

    private static final DateTimeFormatter FILE_DATE = DateTimeFormatter.BASIC_ISO_DATE;

    private final NotepadService notepadService;

    public NotepadController(NotepadService notepadService) {
        this.notepadService = notepadService;
    }

    /** 读取当前账号的记事；无记录时 content="" / updatedAt=null。 */
    @GetMapping
    public Map<String, Object> get() {
        return ApiResult.ok(notepadService.get(AuthContext.require()));
    }

    /** 保存（upsert）：body 只认 content，userId 一律取登录态。 */
    @PutMapping
    public Map<String, Object> save(@RequestBody(required = false) Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.require();
        if (body == null || !body.containsKey("content")) {
            throw new BizException(BizException.BAD_REQUEST, "缺少 content 字段");
        }
        Object raw = body.get("content");
        // null 视为清空；其余按字符串存，不做裁剪、不截断
        String content = raw == null ? "" : String.valueOf(raw);
        return ApiResult.ok(notepadService.save(content, u));
    }

    /**
     * 导出记事本（增补 v2 §32.2）：{@code GET /api/notepad/export} → UTF-8 .txt。
     * <p>文件名 {@code 记事本-yyyyMMdd.txt}；中文只走 {@code filename*=UTF-8''}，
     * {@code filename=} 保持纯 ASCII（否则 Tomcat 会整条丢掉 Content-Disposition）。
     * <p>内容为空时按业务错误返回 {@code {code:400,message:"记事本为空"}}（HTTP 200）。
     */
    @GetMapping("/export")
    public void export(HttpServletResponse resp) throws IOException {
        NotepadService.ExportFile file = notepadService.export(AuthContext.require());
        String stamp = LocalDate.now().format(FILE_DATE);
        String encoded = URLEncoder.encode(file.fileName(), StandardCharsets.UTF_8).replace("+", "%20");
        resp.setContentType("text/plain;charset=UTF-8");
        resp.setHeader("Content-Disposition",
                "attachment; filename=\"notepad-" + stamp + ".txt\"; filename*=UTF-8''" + encoded);
        resp.setHeader("Cache-Control", "no-store");
        resp.setContentLength(file.bytes().length);
        resp.getOutputStream().write(file.bytes());
        resp.flushBuffer();
        log.info("导出记事本：{} 字节（{}）", file.bytes().length, file.fileName());
    }
}
