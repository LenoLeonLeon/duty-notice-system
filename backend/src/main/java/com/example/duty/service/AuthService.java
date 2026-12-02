package com.example.duty.service;

import com.example.duty.common.AuthContext;
import com.example.duty.common.BizException;
import com.example.duty.common.JwtUtil;
import com.example.duty.entity.Org;
import com.example.duty.entity.SysUser;
import com.example.duty.repo.OrgRepository;
import com.example.duty.repo.SysUserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 登录与当前用户。
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final SysUserRepository userRepo;
    private final OrgRepository orgRepo;
    private final JwtUtil jwtUtil;
    private final LogService logService;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public AuthService(SysUserRepository userRepo, OrgRepository orgRepo, JwtUtil jwtUtil, LogService logService) {
        this.userRepo = userRepo;
        this.orgRepo = orgRepo;
        this.jwtUtil = jwtUtil;
        this.logService = logService;
    }

    public Map<String, Object> login(String username, String password) {
        if (username == null || username.isBlank() || password == null || password.isEmpty()) {
            throw new BizException(BizException.BAD_REQUEST, "用户名和密码不能为空");
        }
        SysUser user = userRepo.findByUsername(username.trim())
                .orElseThrow(() -> new BizException(BizException.UNAUTHORIZED, "用户名或密码错误"));
        if (!encoder.matches(password, user.getPassword())) {
            throw new BizException(BizException.UNAUTHORIZED, "用户名或密码错误");
        }
        if (!Boolean.TRUE.equals(user.getEnabled())) {
            throw new BizException(BizException.FORBIDDEN, "账号已停用，请联系管理员");
        }
        String token = jwtUtil.create(user.getId(), user.getRole(), user.getOrgId());
        log.info("用户 {} 登录成功", user.getUsername());
        logService.write(user.getId(), user.getUsername(), "LOGIN", "auth", "登录成功");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("token", token);
        data.put("user", userView(user));
        return data;
    }

    public Map<String, Object> me() {
        AuthContext.CurrentUser cur = AuthContext.require();
        SysUser user = userRepo.findById(cur.userId())
                .orElseThrow(() -> new BizException(BizException.UNAUTHORIZED, "账号不存在"));
        return userView(user);
    }

    public Map<String, Object> userView(SysUser user) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", user.getId());
        m.put("username", user.getUsername());
        m.put("displayName", user.getDisplayName());
        m.put("role", user.getRole());
        m.put("orgId", user.getOrgId());
        String orgName = user.getOrgId() == null ? null
                : orgRepo.findById(user.getOrgId()).map(Org::getName).orElse(null);
        m.put("orgName", orgName);
        m.put("enabled", user.getEnabled());
        return m;
    }
}
