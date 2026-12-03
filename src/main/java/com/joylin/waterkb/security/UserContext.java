package com.joylin.waterkb.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 统一身份上下文：把"当前请求是谁 / 属于哪个租户 / 用什么方式认证"放进 ThreadLocal。
 */
@Component
@Order(2) // JwtAuthFilter 是 @Order(1)，必须先解析 token
public class UserContext extends OncePerRequestFilter {

    /**
     * JWT Filter 写入 request attribute 的身份对象键
     */
    public static final String JWT_PRINCIPAL = "water.rag.jwt.principal";

    /** 是否允许 X-User/X-Groups/X-Tenant 降级头：仅显式 dev/test profile 或 ALLOW_DEMO_CREDENTIALS=true */
    private final Environment env;
    private final boolean allowDemoCredentials;

    public UserContext(Environment env,
                       @Value("${security.auth.allow-demo-credentials:false}") boolean allowDemoCredentials) {
        this.env = env;
        this.allowDemoCredentials = allowDemoCredentials;
    }

    private static final ThreadLocal<CurrentUser> CURRENT = new ThreadLocal<>();

    public static CurrentUser get() {
        CurrentUser u = CURRENT.get();
        return u == null ? CurrentUser.ANONYMOUS : u;
    }

    public static void clear() { CURRENT.remove(); }

    /**
     * 恢复调用方身份，调用方负责在结束时清理。
     */
    public static void resumeForAsync(CurrentUser user) { CURRENT.set(user); }

    /**
     * 以指定身份执行任务并自动清理上下文。
     */
    public static <T> T callWith(CurrentUser user, Supplier<T> task) {
        CURRENT.set(user);
        try {
            return task.get();
        } finally {
            CURRENT.remove();
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Object jwtPrincipal = request.getAttribute(JWT_PRINCIPAL);
        if (jwtPrincipal instanceof CurrentUser cu) {
            CURRENT.set(cu);
        } else {
            // 演示头仅在显式 dev/test 环境放行；生产环境禁止信任客户端可控的 header
            // （X-Groups: admin 可伪造管理员），一律按匿名处理。
            boolean demoAllowed = env.acceptsProfiles(Profiles.of("dev", "test")) || allowDemoCredentials;
            if (!demoAllowed) {
                CURRENT.set(CurrentUser.ANONYMOUS);
                try { chain.doFilter(request, response); } finally { CURRENT.remove(); }
                return;
            }
            String user = request.getHeader("X-User");
            String groups = request.getHeader("X-Groups");
            String tenant = request.getHeader("X-Tenant");
            Set<String> groupSet = new LinkedHashSet<>();
            if (groups != null && !groups.isBlank()) {
                Arrays.stream(groups.split(","))
                        .map(String::trim).filter(s -> !s.isEmpty()).forEach(groupSet::add);
            }
            CURRENT.set(new CurrentUser(
                    user == null || user.isBlank() ? "anonymous" : user.trim(),
                    List.copyOf(groupSet),
                    tenant == null || tenant.isBlank() ? "default" : tenant.trim(),
                    "header"));
        }
        try {
            chain.doFilter(request, response);
        } finally {
            CURRENT.remove();
        }
    }

    /**
     * 不可变的当前用户值对象。两参数构造保留兼容旧调用/单测（默认租户 default）。
     */
    public record CurrentUser(String userId, List<String> groups, String tenantId, String authType) {

        public CurrentUser(String userId, List<String> groups) {
            this(userId, groups, "default", "header");
        }

        public static final CurrentUser ANONYMOUS =
                new CurrentUser("anonymous", List.of(), "default", "anonymous");

        /**
         * 获取Anonymous标志。
         */
        public boolean isAnonymous() {
            return "anonymous".equals(userId);
        }

        public boolean hasGroup(String group) { return groups.contains(group); }
    }
}
