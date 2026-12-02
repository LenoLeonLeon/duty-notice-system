package com.example.duty.common;

import com.example.duty.entity.Org;
import com.example.duty.repo.OrgRepository;
import org.springframework.stereotype.Component;

/**
 * 可见范围推导（增补 v2 §33.1）。
 *
 * <p>访客（{@code role=GUEST}）不新增角色枚举，可见范围**完全由 org_id 推导**：
 * <ul>
 *   <li>org=中心（level=2 / parent_id 为空）→ 与 {@code HQ} 同口径：全部通知、事项记录</li>
 *   <li>org=一部/二部/技术组 → 与 {@code DEPT} 同口径：只看接收单位含本单位的通知</li>
 * </ul>
 * 部门级访客是否能用周工作安排/参会由各自服务再判（按组织名），这里只管「读范围」。
 */
@Component
public class ScopeService {

    /** 组织名含该词即为技术组（与 AttendService 口径一致）。 */
    public static final String TECH_ROOM = "技术组";

    private final OrgRepository orgRepo;

    public ScopeService(OrgRepository orgRepo) {
        this.orgRepo = orgRepo;
    }

    /** 中心级：管理员/中心天然是，访客看其归属是否中心。 */
    public boolean isHqLevel(AuthContext.CurrentUser u) {
        if (u.isHq()) {
            return true;
        }
        return u.isVisitor() && isHqOrg(u.orgId());
    }

    /**
     * 读范围组织：{@code null} = 不限（中心级全部可见）；
     * 非 null = 只可见「接收单位含该组织」的数据。DEPT 与部门级访客都落到这里。
     */
    public Long readOrgId(AuthContext.CurrentUser u) {
        return isHqLevel(u) ? null : u.orgId();
    }

    /** 归属组织名含「技术组」。 */
    public boolean isTechRoom(AuthContext.CurrentUser u) {
        if (u.orgId() == null) {
            return false;
        }
        Org org = orgRepo.findById(u.orgId()).orElse(null);
        String name = org == null ? null : org.getName();
        return name != null && name.contains(TECH_ROOM);
    }

    /** 中心级组织判定：根组织或 level=2。 */
    private boolean isHqOrg(Long orgId) {
        if (orgId == null) {
            return false;
        }
        Org org = orgRepo.findById(orgId).orElse(null);
        if (org == null) {
            return false;
        }
        return org.getParentId() == null || Integer.valueOf(2).equals(org.getLevel());
    }
}
