package com.example.duty.service;

import com.example.duty.common.AuthContext;
import com.example.duty.common.BizException;
import com.example.duty.common.Json;
import com.example.duty.entity.Org;
import com.example.duty.repo.NoticeRecipientRepository;
import com.example.duty.repo.OrgRepository;
import com.example.duty.repo.SysUserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 组织管理。读开放给所有登录用户（录入页需要选接收单位），写仅 ADMIN。
 */
@Service
public class OrgService {

    private final OrgRepository orgRepo;
    private final SysUserRepository userRepo;
    private final NoticeRecipientRepository recRepo;
    private final LogService logService;

    public OrgService(OrgRepository orgRepo, SysUserRepository userRepo,
                      NoticeRecipientRepository recRepo, LogService logService) {
        this.orgRepo = orgRepo;
        this.userRepo = userRepo;
        this.recRepo = recRepo;
        this.logService = logService;
    }

    public List<Map<String, Object>> list() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Org o : orgRepo.findAllByOrderBySortNoAscIdAsc()) {
            out.add(view(o));
        }
        return out;
    }

    private Map<String, Object> view(Org o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", o.getId());
        m.put("name", o.getName());
        m.put("level", o.getLevel());
        m.put("parentId", o.getParentId());
        m.put("sortNo", o.getSortNo());
        m.put("createdAt", DateParser.format(o.getCreatedAt()));
        return m;
    }

    @Transactional
    public Map<String, Object> create(Map<String, Object> body, AuthContext.CurrentUser operator) {
        String name = Json.str(body, "name");
        if (name == null || name.isBlank()) {
            throw new BizException(BizException.BAD_REQUEST, "组织名称不能为空");
        }
        name = name.trim();
        if (orgRepo.findByName(name).isPresent()) {
            throw new BizException(BizException.CONFLICT, "组织名称已存在：" + name);
        }
        Org o = new Org();
        o.setName(name);
        o.setLevel(Json.integer(body, "level") == null ? 3 : Json.integer(body, "level"));
        o.setParentId(Json.lng(body, "parentId", "parent_id"));
        o.setSortNo(Json.integer(body, "sortNo", "sort_no") == null
                ? (int) orgRepo.count() + 1 : Json.integer(body, "sortNo", "sort_no"));
        o.setCreatedAt(LocalDateTime.now());
        Org saved = orgRepo.save(o);
        logService.write(operator.userId(), operator.username(), "CREATE_ORG", name, "id=" + saved.getId());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", saved.getId());
        return data;
    }

    @Transactional
    public Map<String, Object> update(Long id, Map<String, Object> body, AuthContext.CurrentUser operator) {
        Org o = orgRepo.findById(id)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "组织不存在：" + id));
        String name = Json.str(body, "name");
        if (name != null && !name.isBlank() && !name.trim().equals(o.getName())) {
            String target = name.trim();
            if (orgRepo.findByName(target).isPresent()) {
                throw new BizException(BizException.CONFLICT, "组织名称已存在：" + target);
            }
            o.setName(target);
        }
        if (body != null && body.containsKey("level")) {
            o.setLevel(Json.integer(body, "level"));
        }
        if (body != null && (body.containsKey("parentId") || body.containsKey("parent_id"))) {
            o.setParentId(Json.lng(body, "parentId", "parent_id"));
        }
        if (body != null && (body.containsKey("sortNo") || body.containsKey("sort_no"))) {
            o.setSortNo(Json.integer(body, "sortNo", "sort_no"));
        }
        orgRepo.save(o);
        logService.write(operator.userId(), operator.username(), "UPDATE_ORG", o.getName(), "id=" + id);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", o.getId());
        return data;
    }

    @Transactional
    public void delete(Long id, AuthContext.CurrentUser operator) {
        Org o = orgRepo.findById(id)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "组织不存在：" + id));
        long users = userRepo.findAllByOrderByIdAsc().stream()
                .filter(u -> id.equals(u.getOrgId())).count();
        if (users > 0) {
            throw new BizException(BizException.CONFLICT, "该组织下还有 " + users + " 个账号，不能删除");
        }
        long child = orgRepo.findAll().stream()
                .filter(x -> id.equals(x.getParentId())).count();
        if (child > 0) {
            throw new BizException(BizException.CONFLICT, "该组织下还有 " + child + " 个子组织，不能删除");
        }
        long notices = recRepo.findByOrgIdOrderByIdAsc(id).size();
        if (notices > 0) {
            throw new BizException(BizException.CONFLICT, "该组织已接收 " + notices + " 条通知，不能删除");
        }
        orgRepo.delete(o);
        logService.write(operator.userId(), operator.username(), "DELETE_ORG", o.getName(), "id=" + id);
    }
}
