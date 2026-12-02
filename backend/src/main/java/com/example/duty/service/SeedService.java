package com.example.duty.service;

import com.example.duty.entity.AiConfig;
import com.example.duty.entity.Org;
import com.example.duty.entity.SysUser;
import com.example.duty.repo.AiConfigRepository;
import com.example.duty.repo.OrgRepository;
import com.example.duty.repo.SysUserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 种子数据（契约第 1 节）：4 个组织、5 个账号（密码 123456，BCrypt）、1 行 AI 配置。
 * 幂等：已存在则跳过，不会覆盖线上改动。
 */
@Service
public class SeedService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SeedService.class);

    private final OrgRepository orgRepo;
    private final SysUserRepository userRepo;
    private final AiConfigRepository aiRepo;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public SeedService(OrgRepository orgRepo, SysUserRepository userRepo, AiConfigRepository aiRepo) {
        this.orgRepo = orgRepo;
        this.userRepo = userRepo;
        this.aiRepo = aiRepo;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        seedOrgs();
        seedUsers();
        seedAiConfig();
    }

    private void seedOrgs() {
        Long campId = ensureOrg("中心", 2, null, 1);
        ensureOrg("一部", 3, campId, 1);
        ensureOrg("二部", 3, campId, 2);
        ensureOrg("技术组", 3, campId, 3);
        log.info("组织种子数据就绪，共 {} 条", orgRepo.count());
    }

    private Long ensureOrg(String name, int level, Long parentId, int sortNo) {
        return orgRepo.findByName(name).map(Org::getId).orElseGet(() -> {
            Org o = new Org();
            o.setName(name);
            o.setLevel(level);
            o.setParentId(parentId);
            o.setSortNo(sortNo);
            o.setCreatedAt(LocalDateTime.now());
            Org saved = orgRepo.save(o);
            log.info("新增组织 {} id={}", name, saved.getId());
            return saved.getId();
        });
    }

    private void seedUsers() {
        String hash = encoder.encode("123456");
        ensureUser("admin", hash, "系统管理员", "ADMIN", null);
        ensureUser("yuser", hash, "中心值班员", "HQ", orgRepo.findByName("中心").map(Org::getId).orElse(null));
        ensureUser("l1user", hash, "一部值班员", "DEPT", orgRepo.findByName("一部").map(Org::getId).orElse(null));
        ensureUser("l2user", hash, "二部值班员", "DEPT", orgRepo.findByName("二部").map(Org::getId).orElse(null));
        ensureUser("juser", hash, "技术组值班员", "DEPT", orgRepo.findByName("技术组").map(Org::getId).orElse(null));
        log.info("账号种子数据就绪，共 {} 条", userRepo.count());
    }

    private void ensureUser(String username, String hash, String displayName, String role, Long orgId) {
        if (userRepo.findByUsername(username).isPresent()) {
            return;
        }
        SysUser u = new SysUser();
        u.setUsername(username);
        u.setPassword(hash);
        u.setDisplayName(displayName);
        u.setRole(role);
        u.setOrgId(orgId);
        u.setEnabled(Boolean.TRUE);
        u.setCreatedAt(LocalDateTime.now());
        userRepo.save(u);
        log.info("新增账号 {} role={} orgId={}", username, role, orgId);
    }

    private void seedAiConfig() {
        if (aiRepo.count() > 0) {
            return;
        }
        AiConfig c = new AiConfig();
        c.setBaseUrl("http://127.0.0.1:11434");
        c.setModel("");
        c.setApiMode("openai");
        c.setTimeoutSec(60);
        c.setEnabled(Boolean.FALSE);
        c.setUpdatedAt(LocalDateTime.now());
        aiRepo.save(c);
        log.info("AI 配置初始化完成（默认未启用）");
    }
}
