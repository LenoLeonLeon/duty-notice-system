package com.example.duty.service;

import com.example.duty.common.AuthContext;
import com.example.duty.common.BizException;
import com.example.duty.common.Json;
import com.example.duty.entity.RecentItem;
import com.example.duty.repo.RecentItemRepository;
import com.example.duty.repo.SysUserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 近期事项：中心 / 部门 / 技术组各自梳理的重点事项，用于应对抽查。
 *
 * <p>权限：ADMIN 一律 403；GUEST 只读；HQ / DEPT 可增删改与归档。
 * <p>隔离：{@code org_id} 一律取登录态，入参里的 orgId 被忽略；
 * 定位/改/删/归档都带 org_id 条件 → 跨单位访问表现为 404，不泄露存在性。
 * <p>「近期」不按时间过滤，列表靠 {@code archived}（0 在办 / 1 已归档）切换。
 */
@Service
public class RecentItemService {

    private static final int MAX_TITLE = 200;
    private static final int MAX_CONTENT = 2000;
    private static final int MAX_CATEGORY = 32;
    private static final int MAX_KEY_POINTS = 1000;

    private static final Map<String, String> PROGRESS_TEXT = Map.of(
            RecentItem.PROGRESS_PENDING, "未落实",
            RecentItem.PROGRESS_DOING, "落实中",
            RecentItem.PROGRESS_DONE, "已落实"
    );

    private final RecentItemRepository repo;
    private final SysUserRepository userRepo;
    private final LogService logService;

    public RecentItemService(RecentItemRepository repo, SysUserRepository userRepo, LogService logService) {
        this.repo = repo;
        this.userRepo = userRepo;
        this.logService = logService;
    }

    // ==================== 权限 ====================

    /** 只读口径：ADMIN 不可用；其它角色需绑定单位。GUEST 也走这里（只读由 assertWritable 再拦）。 */
    private AuthContext.CurrentUser requireReader() {
        AuthContext.CurrentUser u = AuthContext.require();
        if (u.isAdmin()) {
            throw new BizException(BizException.FORBIDDEN, "管理员不使用近期事项");
        }
        if (u.orgId() == null) {
            throw new BizException(BizException.FORBIDDEN, "当前账号未绑定单位，无法使用近期事项");
        }
        return u;
    }

    /** 写口径：在只读基础上再排除 GUEST（领导只读）。 */
    private AuthContext.CurrentUser requireWriter() {
        AuthContext.CurrentUser u = requireReader();
        if (u.isVisitor()) {
            throw new BizException(BizException.FORBIDDEN, "领导账号为只读");
        }
        return u;
    }

    // ==================== 查询 ====================

    @Transactional(readOnly = true)
    public Map<String, Object> list(String archivedRaw, String keyword, String category, String progressRaw) {
        AuthContext.CurrentUser u = requireReader();
        Long orgId = u.orgId();

        String archivedFilter = normalizeArchived(archivedRaw);
        String progress = progressRaw == null ? "" : progressRaw.trim().toUpperCase(Locale.ROOT);
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        String cat = category == null ? "" : category.trim();

        List<Map<String, Object>> out = new ArrayList<>();
        for (RecentItem r : repo.findByOrgIdOrderByItemDateDescIdDesc(orgId)) {
            int arch = r.getArchived() == null ? 0 : r.getArchived();
            if ("0".equals(archivedFilter) && arch != 0) continue;
            if ("1".equals(archivedFilter) && arch != 1) continue;
            if (!progress.isEmpty() && !progress.equals(r.getProgress())) continue;
            if (!cat.isEmpty() && !cat.equals(r.getCategory() == null ? "" : r.getCategory())) continue;
            if (!kw.isEmpty() && !matches(r, kw)) continue;
            out.add(view(r));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("items", out);
        data.put("total", out.size());
        return data;
    }

    private boolean matches(RecentItem r, String kw) {
        return contains(r.getTitle(), kw) || contains(r.getContent(), kw) || contains(r.getKeyPoints(), kw);
    }

    private static boolean contains(String s, String kw) {
        return s != null && s.toLowerCase(Locale.ROOT).contains(kw);
    }

    private static String normalizeArchived(String raw) {
        String v = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (v.isEmpty() || "0".equals(v) || "false".equals(v)) return "0";
        if ("1".equals(v) || "true".equals(v)) return "1";
        if ("all".equals(v)) return "all";
        throw new BizException(BizException.BAD_REQUEST, "archived 只能取 0 / 1 / all，实际为：" + raw);
    }

    // ==================== 写 ====================

    @Transactional
    public Map<String, Object> create(Map<String, Object> body) {
        AuthContext.CurrentUser u = requireWriter();

        RecentItem row = new RecentItem();
        row.setOrgId(u.orgId());
        row.setCreatorId(u.userId());
        row.setTitle(requireTitle(body));
        row.setCategory(optText(body, MAX_CATEGORY, "category"));
        row.setContent(optText(body, MAX_CONTENT, "content"));
        row.setKeyPoints(optText(body, MAX_KEY_POINTS, "keyPoints", "key_points"));
        row.setProgress(normalizeProgress(Json.str(body, "progress"), true));
        row.setItemDate(parseDate(Json.str(body, "itemDate", "item_date")));
        row.setArchived(0);

        LocalDateTime now = LocalDateTime.now();
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        RecentItem saved = repo.save(row);

        logService.write(u.userId(), u.username(), "RECENT_ITEM_CREATE", "recent_item",
                "新增近期事项 id=" + saved.getId() + " " + saved.getTitle());
        return view(saved);
    }

    @Transactional
    public Map<String, Object> update(Long id, Map<String, Object> body) {
        AuthContext.CurrentUser u = requireWriter();
        RecentItem row = repo.findByIdAndOrgId(id, u.orgId())
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "事项不存在：" + id));

        // 部分更新：只有请求里带上来的字段才改
        if (has(body, "title")) row.setTitle(requireTitle(body));
        if (has(body, "category")) row.setCategory(optText(body, MAX_CATEGORY, "category"));
        if (has(body, "content")) row.setContent(optText(body, MAX_CONTENT, "content"));
        if (has(body, "keyPoints", "key_points")) row.setKeyPoints(optText(body, MAX_KEY_POINTS, "keyPoints", "key_points"));
        if (has(body, "progress")) row.setProgress(normalizeProgress(Json.str(body, "progress"), false));
        if (has(body, "itemDate", "item_date")) row.setItemDate(parseDate(Json.str(body, "itemDate", "item_date")));
        if (has(body, "archived")) row.setArchived(Boolean.TRUE.equals(Json.bool(body, "archived")) ? 1 : 0);
        row.setUpdatedAt(LocalDateTime.now());

        RecentItem saved = repo.save(row);
        logService.write(u.userId(), u.username(), "RECENT_ITEM_UPDATE", "recent_item", "修改近期事项 id=" + id);
        return view(saved);
    }

    @Transactional
    public void delete(Long id) {
        AuthContext.CurrentUser u = requireWriter();
        RecentItem row = repo.findByIdAndOrgId(id, u.orgId())
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "事项不存在：" + id));
        repo.delete(row);
        logService.write(u.userId(), u.username(), "RECENT_ITEM_DELETE", "recent_item",
                "删除近期事项 id=" + id + " " + row.getTitle());
    }

    @Transactional
    public Map<String, Object> setArchived(Long id, Map<String, Object> body) {
        AuthContext.CurrentUser u = requireWriter();
        RecentItem row = repo.findByIdAndOrgId(id, u.orgId())
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "事项不存在：" + id));
        Boolean archived = Json.bool(body, "archived");
        if (archived == null) {
            throw new BizException(BizException.BAD_REQUEST, "缺少 archived 字段");
        }
        row.setArchived(archived ? 1 : 0);
        row.setUpdatedAt(LocalDateTime.now());
        RecentItem saved = repo.save(row);
        logService.write(u.userId(), u.username(), archived ? "RECENT_ITEM_ARCHIVE" : "RECENT_ITEM_UNARCHIVE",
                "recent_item", (archived ? "归档" : "取消归档") + "近期事项 id=" + id);
        return view(saved);
    }

    // ==================== 字段处理 ====================

    private boolean has(Map<String, Object> body, String... keys) {
        if (body == null) return false;
        for (String k : keys) {
            if (body.containsKey(k)) return true;
        }
        return false;
    }

    private String requireTitle(Map<String, Object> body) {
        String t = Json.str(body, "title");
        String v = t == null ? "" : t.trim();
        if (v.isEmpty()) {
            throw new BizException(BizException.BAD_REQUEST, "标题（title）不能为空");
        }
        if (v.length() > MAX_TITLE) {
            throw new BizException(BizException.BAD_REQUEST,
                    "标题（title）最多 " + MAX_TITLE + " 字，实际 " + v.length() + " 字");
        }
        return v;
    }

    private String optText(Map<String, Object> body, int max, String... keys) {
        String raw = Json.str(body, keys);
        if (raw == null) return null;
        String v = raw.trim();
        if (v.length() > max) {
            throw new BizException(BizException.BAD_REQUEST,
                    keys[0] + " 最多 " + max + " 字，实际 " + v.length() + " 字");
        }
        return v.isEmpty() ? null : v;
    }

    /** progress 只认三个枚举；缺省（新建）取 PENDING。 */
    private String normalizeProgress(String raw, boolean allowDefault) {
        String v = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (v.isEmpty()) {
            if (allowDefault) return RecentItem.PROGRESS_PENDING;
            throw new BizException(BizException.BAD_REQUEST, "落实情况（progress）不能为空");
        }
        if (!PROGRESS_TEXT.containsKey(v)) {
            throw new BizException(BizException.BAD_REQUEST,
                    "落实情况（progress）只能是 PENDING / DOING / DONE，实际为：" + raw);
        }
        return v;
    }

    private LocalDate parseDate(String raw) {
        String v = raw == null ? "" : raw.trim();
        if (v.isEmpty()) return LocalDate.now();
        // 兼容 2026-12-06 与 2026-12-06T00:00:00.000Z 两种前端取值
        String day = v.length() >= 10 ? v.substring(0, 10) : v;
        try {
            return LocalDate.parse(day);
        } catch (Exception e) {
            throw new BizException(BizException.BAD_REQUEST, "日期格式应为 yyyy-MM-dd，实际为：" + raw);
        }
    }

    // ==================== 出参 ====================

    private Map<String, Object> view(RecentItem r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("title", r.getTitle());
        m.put("category", r.getCategory());
        m.put("itemDate", r.getItemDate() == null ? null : r.getItemDate().toString());
        m.put("progress", r.getProgress());
        m.put("progressText", PROGRESS_TEXT.getOrDefault(r.getProgress(), "未落实"));
        m.put("keyPoints", r.getKeyPoints());
        m.put("content", r.getContent());
        m.put("archived", Integer.valueOf(1).equals(r.getArchived()));
        m.put("creatorName", creatorName(r.getCreatorId()));
        m.put("createdAt", DateParser.format(r.getCreatedAt()));
        m.put("updatedAt", DateParser.format(r.getUpdatedAt()));
        return m;
    }

    private String creatorName(Long userId) {
        if (userId == null) return null;
        return userRepo.findById(userId)
                .map(x -> x.getDisplayName() == null ? x.getUsername() : x.getDisplayName())
                .orElse(null);
    }
}
