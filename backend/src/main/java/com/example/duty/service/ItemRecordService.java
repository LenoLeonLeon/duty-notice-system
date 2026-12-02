package com.example.duty.service;

import com.example.duty.common.AuthContext;
import com.example.duty.common.BizException;
import com.example.duty.common.Json;
import com.example.duty.entity.ItemRecord;
import com.example.duty.repo.ItemRecordRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 事项记录（增补 v2 §35.1 起全账号开放，5 列表格）。
 *
 * <p>权限：读 —— ADMIN / HQ / DEPT / GUEST 都可；写（增/改/删）——
 * ADMIN / HQ / DEPT 可，**GUEST 只读**（沿用 §33.2 只读原则，文案「访客账号为只读，仅可使用记事本」）。
 *
 * <p>隔离：user_id 一律取自登录态，任何入参里的 userId 都被忽略；
 * 定位/改/删都带 user_id 条件，A 账号碰不到 B 账号的行。
 *
 * <p>行序：sort_no 由后端维护，新增追加到末尾，删除后重排为 1..N；GET 的 seq 按当前顺序现算。
 */
@Service
public class ItemRecordService {

    /** 各列上限，与表结构一致 */
    private static final int MAX_DATE_TEXT = 50;
    private static final int MAX_ITEM = 500;
    private static final int MAX_HANDLER = 100;
    private static final int MAX_NOTE = 1000;

    private final ItemRecordRepository repo;
    private final LogService logService;

    public ItemRecordService(ItemRecordRepository repo, LogService logService) {
        this.repo = repo;
        this.logService = logService;
    }

    /** 列表：按 sort_no 升序，seq 为从 1 起的当前行号。 */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> list() {
        AuthContext.CurrentUser user = AuthContext.require();
        List<ItemRecord> rows = repo.findByUserIdOrderBySortNoAscIdAsc(user.userId());
        List<Map<String, Object>> out = new ArrayList<>(rows.size());
        int seq = 1;
        for (ItemRecord r : rows) {
            out.add(view(r, seq++));
        }
        return out;
    }

    /** 新增一行（字段可全空 = 空白行），sort_no 追加到末尾。 */
    @Transactional
    public Map<String, Object> create(Map<String, Object> body) {
        AuthContext.CurrentUser user = AuthContext.requireWritable();
        Long userId = user.userId();

        ItemRecord row = new ItemRecord();
        row.setUserId(userId);
        row.setSortNo(repo.maxSortNo(userId) + 1);
        row.setDateText(text(body, "dateText", "date", MAX_DATE_TEXT));
        row.setItem(text(body, "item", MAX_ITEM));
        row.setHandler(text(body, "handler", MAX_HANDLER));
        row.setNote(text(body, "note", MAX_NOTE));

        LocalDateTime now = LocalDateTime.now();
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        ItemRecord saved = repo.save(row);

        logService.write(user.userId(), user.username(), "ITEM_RECORD_CREATE", "item_record",
                "新增事项记录 id=" + saved.getId());
        return view(saved, saved.getSortNo() == null ? 1 : saved.getSortNo());
    }

    /** 更新自己账号的一行；body 里出现的字段才改，缺省字段保持原值。 */
    @Transactional
    public Map<String, Object> update(Long id, Map<String, Object> body) {
        AuthContext.CurrentUser user = AuthContext.requireWritable();
        ItemRecord row = requireOwned(id, user.userId());

        if (has(body, "dateText", "date")) {
            row.setDateText(text(body, "dateText", "date", MAX_DATE_TEXT));
        }
        if (has(body, "item")) {
            row.setItem(text(body, "item", MAX_ITEM));
        }
        if (has(body, "handler")) {
            row.setHandler(text(body, "handler", MAX_HANDLER));
        }
        if (has(body, "note")) {
            row.setNote(text(body, "note", MAX_NOTE));
        }
        row.setUpdatedAt(LocalDateTime.now());
        ItemRecord saved = repo.save(row);

        logService.write(user.userId(), user.username(), "ITEM_RECORD_UPDATE", "item_record",
                "修改事项记录 id=" + saved.getId());
        return view(saved, seqOf(saved));
    }

    /** 删除自己账号的一行，并把剩余行重排为 1..N（不留空洞）。 */
    @Transactional
    public void delete(Long id) {
        AuthContext.CurrentUser user = AuthContext.requireWritable();
        ItemRecord row = requireOwned(id, user.userId());
        repo.delete(row);

        // 重排：按原顺序把剩余行的 sort_no 压成 1..N
        List<ItemRecord> rest = repo.findByUserIdOrderBySortNoAscIdAsc(user.userId());
        int seq = 1;
        for (ItemRecord r : rest) {
            if (r.getSortNo() == null || r.getSortNo() != seq) {
                r.setSortNo(seq);
                repo.save(r);
            }
            seq++;
        }

        logService.write(user.userId(), user.username(), "ITEM_RECORD_DELETE", "item_record",
                "删除事项记录 id=" + id + "，剩余行已重排");
    }

    private ItemRecord requireOwned(Long id, Long userId) {
        if (id == null) {
            throw new BizException(BizException.BAD_REQUEST, "缺少记录 id");
        }
        return repo.findByIdAndUserId(id, userId).orElseThrow(
                () -> new BizException(BizException.NOT_FOUND, "记录不存在或不属于当前账号"));
    }

    /** 当前顺序下该行的行号（1 起）。 */
    private int seqOf(ItemRecord row) {
        List<ItemRecord> rows = repo.findByUserIdOrderBySortNoAscIdAsc(row.getUserId());
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).getId().equals(row.getId())) {
                return i + 1;
            }
        }
        return row.getSortNo() == null ? 1 : row.getSortNo();
    }

    private static boolean has(Map<String, Object> body, String... keys) {
        if (body == null) {
            return false;
        }
        for (String k : keys) {
            if (body.containsKey(k)) {
                return true;
            }
        }
        return false;
    }

    /** 取字段原文（含长度校验），空串存 null；不做任何日期转换。 */
    private static String text(Map<String, Object> body, String key, int max) {
        return text(body, new String[]{key}, max);
    }

    private static String text(Map<String, Object> body, String key, String alias, int max) {
        return text(body, new String[]{key, alias}, max);
    }

    private static String text(Map<String, Object> body, String[] keys, int max) {
        String s = Json.str(body, keys);
        if (s == null) {
            return null;
        }
        if (!s.isEmpty() && s.length() > max) {
            throw new BizException(BizException.BAD_REQUEST,
                    "字段「" + keys[0] + "」长度超限（最多 " + max + " 字符，实际 " + s.length() + "）");
        }
        return s.isEmpty() ? null : s;
    }

    /** 出参：{id, seq, dateText, item, handler, note, updatedAt} */
    private static Map<String, Object> view(ItemRecord r, int seq) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("seq", seq);
        m.put("dateText", r.getDateText() == null ? "" : r.getDateText());
        m.put("item", r.getItem() == null ? "" : r.getItem());
        m.put("handler", r.getHandler() == null ? "" : r.getHandler());
        m.put("note", r.getNote() == null ? "" : r.getNote());
        m.put("updatedAt", r.getUpdatedAt() == null ? null : r.getUpdatedAt().format(DateParser.OUT_FMT));
        return m;
    }
}
