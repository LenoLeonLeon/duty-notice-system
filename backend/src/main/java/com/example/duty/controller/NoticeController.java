package com.example.duty.controller;

import com.example.duty.common.ApiResult;
import com.example.duty.common.AuthContext;
import com.example.duty.common.BizException;
import com.example.duty.common.Json;
import com.example.duty.service.AiService;
import com.example.duty.service.NoticeService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 通知接口（契约第 6 节）。
 */
@RestController
@RequestMapping("/api/notices")
public class NoticeController {

    private final NoticeService noticeService;
    private final AiService aiService;

    public NoticeController(NoticeService noticeService, AiService aiService) {
        this.noticeService = noticeService;
        this.aiService = aiService;
    }

    /**
     * AI 解析：任何角色都可用（录入页用），失败回退不报错。
     * <p>§24.2：只解析正文，标题只用来剥离，不参与时间解析；
     * ：基准日期取 {@code noticeDate}（缺省今天）；
     * ：返回体额外带 contact / phone。
     */
    @PostMapping("/ai-parse")
    public Map<String, Object> aiParse(@RequestBody(required = false) Map<String, Object> body) {
        AuthContext.require();
        return ApiResult.ok(aiService.parseNotice(Json.str(body, "content", "text"),
                Json.str(body, "title"), parseBaseDate(Json.str(body, "noticeDate", "notice_date"))));
    }

    /** noticeDate（yyyy-MM-dd）→ 基准日；空白/非法一律回落今天，AI 解析不因日期格式失败。 */
    private LocalDate parseBaseDate(String raw) {
        if (raw == null || raw.isBlank()) {
            return LocalDate.now();
        }
        String s = raw.trim().replace('/', '-').replace('.', '-');
        if (s.length() > 10) {
            s = s.substring(0, 10);
        }
        try {
            return LocalDate.parse(s);
        } catch (RuntimeException e) {
            return LocalDate.now();
        }
    }

    @GetMapping
    public Map<String, Object> list(@RequestParam(defaultValue = "all") String tab,
                                    @RequestParam(required = false) List<String> workTypes,
                                    @RequestParam(defaultValue = "simple") String view,
                                    @RequestParam(defaultValue = "createdAt") String sort,
                                    @RequestParam(defaultValue = "desc") String order,
                                    @RequestParam(required = false) String keyword,
                                    @RequestParam(defaultValue = "1") int page,
                                    @RequestParam(defaultValue = "50") int size,
                                    @RequestParam(required = false) String unaccepted) {
        AuthContext.CurrentUser u = AuthContext.require();
        NoticeService.ListQuery q = new NoticeService.ListQuery(
                tab, normalizeTypes(workTypes), view, sort, order, keyword, page, size,
                flag(unaccepted));
        return ApiResult.ok(noticeService.list(q, u));
    }

    // ==================== 跨页全选 / 批量 ====================

    /**
     * 当前筛选下的全部通知 id（与列表同一套筛选与 buildWhere），供「选择全部 N 条」。
     * 放在 /{id} 之前声明，语义上也更直观。
     */
    @GetMapping("/ids")
    public Map<String, Object> ids(@RequestParam(defaultValue = "all") String tab,
                                   @RequestParam(required = false) List<String> workTypes,
                                   @RequestParam(defaultValue = "createdAt") String sort,
                                   @RequestParam(defaultValue = "desc") String order,
                                   @RequestParam(required = false) String keyword,
                                   @RequestParam(required = false) String unaccepted) {
        AuthContext.CurrentUser u = AuthContext.require();
        NoticeService.ListQuery q = new NoticeService.ListQuery(
                tab, normalizeTypes(workTypes), "simple", sort, order, keyword, 1, 1,
                flag(unaccepted));
        return ApiResult.ok(noticeService.listIds(q, u));
    }

    @PostMapping("/batch/complete")
    public Map<String, Object> batchComplete(@RequestBody(required = false) Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.requireCamp();
        return ApiResult.ok(noticeService.batchComplete(ids(body), u));
    }

    @PostMapping("/batch/uncomplete")
    public Map<String, Object> batchUncomplete(@RequestBody(required = false) Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.requireCamp();
        return ApiResult.ok(noticeService.batchUncomplete(ids(body), u));
    }

    @PostMapping("/batch/remind")
    public Map<String, Object> batchRemind(@RequestBody(required = false) Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.requireCamp();
        return ApiResult.ok(noticeService.batchRemind(ids(body),
                Json.longs(body, "orgIds", "org_ids"), u));
    }

    @PostMapping("/batch/delete")
    public Map<String, Object> batchDelete(@RequestBody(required = false) Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.requireCamp();
        return ApiResult.ok(noticeService.batchDelete(ids(body), u));
    }

    @PostMapping("/batch/accept")
    public Map<String, Object> batchAccept(@RequestBody(required = false) Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.requireUnit();
        return ApiResult.ok(noticeService.batchAccept(ids(body), u));
    }

    @PostMapping("/batch/unit-complete")
    public Map<String, Object> batchUnitComplete(@RequestBody(required = false) Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.requireUnit();
        return ApiResult.ok(noticeService.batchUnitComplete(ids(body), u));
    }

    @PostMapping("/batch/unit-uncomplete")
    public Map<String, Object> batchUnitUncomplete(@RequestBody(required = false) Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.requireUnit();
        return ApiResult.ok(noticeService.batchUnitUncomplete(ids(body), u));
    }

    private List<Long> ids(Map<String, Object> body) {
        return Json.longs(body, "ids", "noticeIds", "notice_ids");
    }

    @GetMapping("/{id}")
    public Map<String, Object> detail(@PathVariable Long id) {
        return ApiResult.ok(noticeService.detail(id, AuthContext.require()));
    }

    /**
     * 录入通知：中心/管理员录入按接收单位可见（SHARED）；
     * 分队/技术组录入强制 PRIVATE 且接收单位固定为自己单位，因此 DEPT 也放行到业务层。
     */
    @PostMapping
    public Map<String, Object> create(@RequestBody(required = false) Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.require();
        if (!u.isCamp() && !u.isUnit()) {
            throw new BizException(BizException.FORBIDDEN, "无权录入通知");
        }
        return ApiResult.ok(noticeService.create(body, u));
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable Long id,
                                      @RequestBody(required = false) Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.requireCamp();
        return ApiResult.ok(noticeService.update(id, body, u));
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable Long id) {
        AuthContext.CurrentUser u = AuthContext.requireCamp();
        noticeService.delete(id, u);
        return ApiResult.ok();
    }

    // ==================== 回收站 ====================

    /** 回收站列表：按放入时间倒序。 */
    @GetMapping("/recycle")
    public Map<String, Object> recycle() {
        AuthContext.requireCamp();
        return ApiResult.ok(noticeService.recycle());
    }

    /** 立即执行一次自动清理（保留期读 app.notice.recycle-retain-days，默认 3 天）。 */
    @PostMapping("/recycle/cleanup")
    public Map<String, Object> cleanupRecycle() {
        AuthContext.CurrentUser u = AuthContext.requireCamp();
        return ApiResult.ok(noticeService.cleanupRecycle(u));
    }

    /** 从回收站恢复。 */
    @PostMapping("/{id}/restore")
    public Map<String, Object> restore(@PathVariable Long id) {
        AuthContext.CurrentUser u = AuthContext.requireCamp();
        return ApiResult.ok(noticeService.restore(id, u));
    }

    /** 彻底删除（物理删除，级联删节点与接收记录）。 */
    @DeleteMapping("/{id}/purge")
    public Map<String, Object> purgeOne(@PathVariable Long id) {
        AuthContext.CurrentUser u = AuthContext.requireCamp();
        return ApiResult.ok(noticeService.purgeOne(id, u));
    }

    @PostMapping("/{id}/remind")
    public Map<String, Object> remind(@PathVariable Long id,
                                      @RequestBody(required = false) Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.requireCamp();
        return ApiResult.ok(noticeService.remind(id, Json.longs(body, "orgIds", "org_ids"), u));
    }

    @PostMapping("/{id}/complete")
    public Map<String, Object> complete(@PathVariable Long id) {
        AuthContext.CurrentUser u = AuthContext.requireCamp();
        return ApiResult.ok(noticeService.complete(id, u));
    }

    @PostMapping("/{id}/uncomplete")
    public Map<String, Object> uncomplete(@PathVariable Long id) {
        AuthContext.CurrentUser u = AuthContext.requireCamp();
        return ApiResult.ok(noticeService.uncomplete(id, u));
    }

    @PostMapping("/{id}/accept")
    public Map<String, Object> accept(@PathVariable Long id) {
        AuthContext.CurrentUser u = AuthContext.requireUnit();
        return ApiResult.ok(noticeService.accept(id, u));
    }

    @PostMapping("/{id}/unit-complete")
    public Map<String, Object> unitComplete(@PathVariable Long id) {
        AuthContext.CurrentUser u = AuthContext.requireUnit();
        return ApiResult.ok(noticeService.unitComplete(id, u));
    }

    @PostMapping("/{id}/unit-uncomplete")
    public Map<String, Object> unitUncomplete(@PathVariable Long id) {
        AuthContext.CurrentUser u = AuthContext.requireUnit();
        return ApiResult.ok(noticeService.unitUncomplete(id, u));
    }

    @PostMapping("/{id}/nodes/{nodeId}/done")
    public Map<String, Object> nodeDone(@PathVariable Long id, @PathVariable Long nodeId) {
        AuthContext.CurrentUser u = AuthContext.require();
        return ApiResult.ok(noticeService.nodeDone(id, nodeId, true, u));
    }

    @PostMapping("/{id}/nodes/{nodeId}/undo")
    public Map<String, Object> nodeUndo(@PathVariable Long id, @PathVariable Long nodeId) {
        AuthContext.CurrentUser u = AuthContext.require();
        return ApiResult.ok(noticeService.nodeDone(id, nodeId, false, u));
    }

    @PostMapping("/{id}/ack-type-change")
    public Map<String, Object> ackTypeChange(@PathVariable Long id) {
        AuthContext.CurrentUser u = AuthContext.require();
        return ApiResult.ok(noticeService.ackTypeChange(id, u));
    }

    // ==================== 批注 / 置顶 / 提醒 ====================

    /**
     * 旧「写备注」路由：**§55.3 起保留但内部转调批注**，落点与空内容语义
     * 与新接口完全一致，只为防外部脚本断链（前端不再调用）。
     */
    @PutMapping("/{id}/remark")
    public Map<String, Object> remark(@PathVariable Long id,
                                      @RequestBody(required = false) Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.require();
        return ApiResult.ok(noticeService.remark(id, body, u));
    }

    /**
     * 写批注：body {@code {content}}，一条路由按角色分流 ——
     * 中心/管理员 → 更新 {@code notice.note}（留空 = 清空）；部门/技术组/领导 → 自己的
     * {@code notice_annotation} 行（留空 = 删除自己那条）；所有写入都触发。返回详情。
     */
    @PutMapping("/{id}/annotation")
    public Map<String, Object> annotation(@PathVariable Long id,
                                          @RequestBody(required = false) Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.require();
        return ApiResult.ok(noticeService.annotation(id, body, u));
    }

    /**
     * 催办，仅领导（GUEST）；body {content}（可空，超 200 字截断）。
     * 可重复催办，每次新增一条；不改签收状态、不触发「有改动」。非领导 403。
     */
    @PostMapping("/{id}/urge")
    public Map<String, Object> urge(@PathVariable Long id,
                                    @RequestBody(required = false) Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.require();
        return ApiResult.ok(noticeService.urge(id, body, u));
    }

    /** 置顶（只影响当前账号的列表顺序）。 */
    @PostMapping("/{id}/pin")
    public Map<String, Object> pin(@PathVariable Long id) {
        AuthContext.CurrentUser u = AuthContext.require();
        return ApiResult.ok(noticeService.pin(id, u));
    }

    @DeleteMapping("/{id}/pin")
    public Map<String, Object> unpin(@PathVariable Long id) {
        AuthContext.CurrentUser u = AuthContext.require();
        return ApiResult.ok(noticeService.unpin(id, u));
    }

    /** 设置提醒：body {remindAt:"yyyy-MM-dd HH:mm"}，已有则覆盖。 */
    @PutMapping("/{id}/reminder")
    public Map<String, Object> setReminder(@PathVariable Long id,
                                          @RequestBody(required = false) Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.require();
        return ApiResult.ok(noticeService.setReminder(id, body, u));
    }

    @DeleteMapping("/{id}/reminder")
    public Map<String, Object> cancelReminder(@PathVariable Long id) {
        AuthContext.CurrentUser u = AuthContext.require();
        return ApiResult.ok(noticeService.cancelReminder(id, u));
    }

    /** 到点提醒：返回本次弹出的提醒并立刻置 fired=1（同一条只弹一次）。 */
    @GetMapping("/reminders/due")
    public Map<String, Object> dueReminders() {
        AuthContext.CurrentUser u = AuthContext.require();
        return ApiResult.ok(noticeService.dueReminders(u));
    }

    /** 清理旧通知：仅 ADMIN（R7）。 */
    @PostMapping("/purge")
    public Map<String, Object> purge(@RequestBody(required = false) Map<String, Object> body) {
        AuthContext.CurrentUser u = AuthContext.requireAdmin();
        String beforeDate = Json.str(body, "beforeDate", "before_date", "date");
        if (beforeDate == null || beforeDate.isBlank()) {
            throw new BizException(BizException.BAD_REQUEST, "beforeDate 不能为空，格式 yyyy-MM-dd");
        }
        return ApiResult.ok(noticeService.purge(beforeDate, u));
    }

    /**
     * 布尔型 query 参数统一解析 —— {@code 1} / {@code true}（不分大小写）视为开启，
     * 缺省、{@code 0}、{@code false} 及其它一律关闭。
     */
    private boolean flag(String value) {
        if (value == null) {
            return false;
        }
        String v = value.trim();
        return "1".equals(v) || "true".equalsIgnoreCase(v);
    }

    /** workTypes 既支持 ?workTypes=LONG,SHORT 也支持重复参数。 */
    private List<String> normalizeTypes(List<String> raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (String item : raw) {
            if (item == null) {
                continue;
            }
            for (String part : item.split(",")) {
                String t = part.trim().toUpperCase();
                if ("LONG".equals(t) || "SHORT".equals(t)) {
                    if (!out.contains(t)) {
                        out.add(t);
                    }
                }
            }
        }
        return out;
    }
}
