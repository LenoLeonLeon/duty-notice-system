package com.example.duty.service;

import com.example.duty.common.AuthContext;
import com.example.duty.common.BizException;
import com.example.duty.common.Json;
import com.example.duty.entity.Org;
import com.example.duty.entity.SysUser;
import com.example.duty.repo.OrgRepository;
import com.example.duty.repo.SysUserRepository;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 账号管理（仅 ADMIN）。
 */
@Service
public class UserService {

    /** 增补 v2 §31.4：role 新增 GUEST（访客）。 */
    private static final List<String> ROLES = List.of("ADMIN", "HQ", "DEPT", "GUEST");

    private final SysUserRepository userRepo;
    private final OrgRepository orgRepo;
    private final LogService logService;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public UserService(SysUserRepository userRepo, OrgRepository orgRepo, LogService logService) {
        this.userRepo = userRepo;
        this.orgRepo = orgRepo;
        this.logService = logService;
    }

    public List<Map<String, Object>> list() {
        Map<Long, String> orgNames = new LinkedHashMap<>();
        orgRepo.findAll().forEach(o -> orgNames.put(o.getId(), o.getName()));
        List<Map<String, Object>> out = new ArrayList<>();
        for (SysUser u : userRepo.findAllByOrderByIdAsc()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", u.getId());
            m.put("username", u.getUsername());
            m.put("displayName", u.getDisplayName());
            m.put("role", u.getRole());
            m.put("orgId", u.getOrgId());
            m.put("orgName", u.getOrgId() == null ? null : orgNames.get(u.getOrgId()));
            m.put("enabled", u.getEnabled());
            m.put("createdAt", DateParser.format(u.getCreatedAt()));
            out.add(m);
        }
        return out;
    }

    @Transactional
    public Map<String, Object> create(Map<String, Object> body, AuthContext.CurrentUser operator) {
        String username = Json.str(body, "username");
        if (username == null || username.isBlank()) {
            throw new BizException(BizException.BAD_REQUEST, "用户名不能为空");
        }
        username = username.trim();
        if (userRepo.existsByUsername(username)) {
            throw new BizException(BizException.CONFLICT, "用户名已存在：" + username);
        }
        String password = Json.strOr(body, "123456", "password");
        if (password.length() < 4) {
            throw new BizException(BizException.BAD_REQUEST, "密码至少 4 位");
        }
        SysUser u = new SysUser();
        u.setUsername(username);
        u.setPassword(encoder.encode(password));
        u.setDisplayName(Json.strOr(body, username, "displayName", "display_name"));
        u.setRole(normalizeRole(Json.str(body, "role")));
        u.setOrgId(validateOrg(Json.lng(body, "orgId", "org_id")));
        // 增补 v2 §33.1：创建访客必须指定归属单位（可见范围由它推导）
        if ("GUEST".equals(u.getRole()) && u.getOrgId() == null) {
            throw new BizException(BizException.BAD_REQUEST, "访客必须指定归属单位");
        }
        u.setEnabled(Boolean.TRUE);
        u.setCreatedAt(LocalDateTime.now());
        SysUser saved = userRepo.save(u);
        logService.write(operator.userId(), operator.username(), "CREATE_USER", username, "role=" + u.getRole());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", saved.getId());
        return data;
    }

    @Transactional
    public Map<String, Object> update(Long id, Map<String, Object> body, AuthContext.CurrentUser operator) {
        SysUser u = userRepo.findById(id)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "账号不存在：" + id));
        String username = Json.str(body, "username");
        if (username != null && !username.isBlank() && !username.trim().equals(u.getUsername())) {
            String target = username.trim();
            if (userRepo.existsByUsername(target)) {
                throw new BizException(BizException.CONFLICT, "用户名已存在：" + target);
            }
            u.setUsername(target);
        }
        // 密码为空表示不改
        String password = Json.str(body, "password");
        if (password != null && !password.isBlank()) {
            if (password.length() < 4) {
                throw new BizException(BizException.BAD_REQUEST, "密码至少 4 位");
            }
            u.setPassword(encoder.encode(password));
        }
        if (body != null && (body.containsKey("displayName") || body.containsKey("display_name"))) {
            u.setDisplayName(Json.str(body, "displayName", "display_name"));
        }
        if (body != null && body.containsKey("role")) {
            u.setRole(normalizeRole(Json.str(body, "role")));
        }
        if (body != null && (body.containsKey("orgId") || body.containsKey("org_id"))) {
            u.setOrgId(validateOrg(Json.lng(body, "orgId", "org_id")));
        }
        // 增补 v2 §33.1：改完仍是访客却没了归属单位 → 拒绝
        if ("GUEST".equals(u.getRole()) && u.getOrgId() == null) {
            throw new BizException(BizException.BAD_REQUEST, "访客必须指定归属单位");
        }
        if (body != null && body.containsKey("enabled")) {
            Boolean en = Json.bool(body, "enabled");
            u.setEnabled(en == null ? Boolean.TRUE : en);
        }
        userRepo.save(u);
        logService.write(operator.userId(), operator.username(), "UPDATE_USER", u.getUsername(), "id=" + id);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", u.getId());
        return data;
    }

    @Transactional
    public void delete(Long id, AuthContext.CurrentUser operator) {
        SysUser u = userRepo.findById(id)
                .orElseThrow(() -> new BizException(BizException.NOT_FOUND, "账号不存在：" + id));
        if (id.equals(operator.userId())) {
            throw new BizException(BizException.CONFLICT, "不能删除当前登录账号");
        }
        userRepo.delete(u);
        logService.write(operator.userId(), operator.username(), "DELETE_USER", u.getUsername(), "id=" + id);
    }

    private String normalizeRole(String role) {
        if (role == null || role.isBlank()) {
            return "DEPT";
        }
        String r = role.trim().toUpperCase();
        if (!ROLES.contains(r)) {
            throw new BizException(BizException.BAD_REQUEST, "角色只能是 ADMIN / HQ / DEPT / GUEST");
        }
        return r;
    }

    private Long validateOrg(Long orgId) {
        if (orgId == null) {
            return null;
        }
        if (orgRepo.findById(orgId).isEmpty()) {
            throw new BizException(BizException.BAD_REQUEST, "组织不存在：" + orgId);
        }
        return orgId;
    }
}
