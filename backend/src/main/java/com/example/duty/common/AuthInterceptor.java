package com.example.duty.common;

import com.example.duty.repo.SysUserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Map;
import java.util.regex.Pattern;

/**
 * 鉴权拦截器：校验 Authorization: Bearer <token>。
 * 不使用 Spring Security 过滤器链。
 *
 * <p>例外：浏览器原生下载带不了请求头（下载管理器接管时更是如此），
 * 所以没有 Bearer 头时允许用导出接口签发的**一次性票据** `?ticket=` 兜底。
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    /**
     * 领导（GUEST）可写的通知接口 / 共两条，全部是
     * **方法 + 精确路径**匹配，预编译正则精确匹配，不放宽成任意后缀，
     * 其它任何 {@code /api/notices/**} 写请求继续 403：
     * <pre>
     * PUT  ^/api/notices/\d+/annotation$
     * POST ^/api/notices/\d+/urge$
     * </pre>
     */
    private static final Pattern GUEST_ANNOTATION_PUT =
            Pattern.compile("^/api/notices/\\d+/annotation$");

    private static final Pattern GUEST_URGE_POST =
            Pattern.compile("^/api/notices/\\d+/urge$");

    private final JwtUtil jwtUtil;
    private final SysUserRepository userRepository;
    private final DownloadTicketStore ticketStore;

    public AuthInterceptor(JwtUtil jwtUtil, SysUserRepository userRepository,
                           DownloadTicketStore ticketStore) {
        this.jwtUtil = jwtUtil;
        this.userRepository = userRepository;
        this.ticketStore = ticketStore;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        Long userId;
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            String token = header.substring("Bearer ".length()).trim();
            Map<String, Object> payload = jwtUtil.verify(token);
            if (payload == null) {
                throw new BizException(BizException.UNAUTHORIZED, "令牌无效或已过期，请重新登录");
            }
            userId = payload.get("userId") instanceof Number n ? n.longValue() : null;
        } else {
            // 兜底：一次性下载票据（取用即销毁）
            userId = ticketStore.consume(request.getParameter("ticket"));
            if (userId == null) {
                throw new BizException(BizException.UNAUTHORIZED, "未携带令牌，请先登录");
            }
        }
        if (userId == null) {
            throw new BizException(BizException.UNAUTHORIZED, "令牌内容不完整，请重新登录");
        }
        // 账号被停用/删除后令牌立即失效
        var user = userRepository.findById(userId).orElse(null);
        if (user == null || !Boolean.TRUE.equals(user.getEnabled())) {
            throw new BizException(BizException.UNAUTHORIZED, "账号不存在或已停用");
        }
        AuthContext.set(new AuthContext.CurrentUser(user.getId(), user.getUsername(),
                user.getRole(), user.getOrgId()));
        assertVisitorReadOnly(request);
        return true;
    }

    /**
     * 访客一律只读：任何非 GET/HEAD/OPTIONS 的 /api 请求都 403，
     * 覆盖通知增删改/完成/撤回/提醒/批量/回收站、备注、置顶、提醒、事项记录、
     * 周工作安排、参会与公差勤务——全部在这一个口子收口，不依赖各控制器自觉。
     *
     * <p>例外：记事本（{@code /api/notepad}，GET 读、PUT 写，各人存各人的），以及
     * 领导（GUEST）专属的两条写接口 —— 批示 {@code PUT .../annotation}、催办 {@code POST .../urge}。
     * 登录接口不带令牌，本来就走不到这里。
     */
    private void assertVisitorReadOnly(HttpServletRequest request) {
        AuthContext.CurrentUser u = AuthContext.get();
        if (u == null || !u.isVisitor()) {
            return;
        }
        String method = request.getMethod();
        if ("GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method)
                || "OPTIONS".equalsIgnoreCase(method)) {
            return;
        }
        String path = request.getRequestURI();
        String ctx = request.getContextPath();
        if (ctx != null && !ctx.isEmpty() && path.startsWith(ctx)) {
            path = path.substring(ctx.length());
        }
        if (path.startsWith("/api/notepad")) {
            return;
        }
        // 批示（领导专属写）。只放行 PUT + 精确路径，其余一律落到下面的 403
        if ("PUT".equalsIgnoreCase(method) && GUEST_ANNOTATION_PUT.matcher(path).matches()) {
            return;
        }
        // 催办（领导专属写）。与批示同口径只认 POST + 精确路径，
        // 尾斜杠 /api/notices/{id}/urge/ 不匹配，继续 403。
        if ("POST".equalsIgnoreCase(method) && GUEST_URGE_POST.matcher(path).matches()) {
            return;
        }
        throw new BizException(BizException.FORBIDDEN, AuthContext.GUEST_READONLY);
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        AuthContext.clear();
    }
}
