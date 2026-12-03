package com.joylin.waterkb.common;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * 生产配置守卫。
 */
@Component
public class ProductionConfigGuard {

    private static final Logger log = LoggerFactory.getLogger(ProductionConfigGuard.class);
    private static final String DEMO_JWT_SECRET = "water-kb-rag-dev-secret-change-in-prod";
    private static final String DEMO_DB_PASSWORD = "rag123";
    private static final String DEMO_AUTH_USERS = "Admin@123456";

    private final Environment env;
    private final String jwtSecret;
    private final String dbPassword;
    private final String authUsers;
    private final boolean requireLogin;
    private final boolean allowDemoCredentials;
    /** 水情数据源：生产禁止 mock（随机假水位流入防汛业务） */
    private final String waterSource;

    /**
     * 构造配置守卫。
     */
    public ProductionConfigGuard(Environment env,
                                 @Value("${security.jwt.secret:}") String jwtSecret,
                                 @Value("${spring.datasource.password:}") String dbPassword,
                                 @Value("${security.auth.users:}") String authUsers,
                                 @Value("${security.auth.require-login:true}") boolean requireLogin,
                                 @Value("${security.auth.allow-demo-credentials:false}") boolean allowDemoCredentials,
                                 @Value("${water.data.source:jdbc}") String waterSource) {
        this.env = env;
        this.jwtSecret = jwtSecret;
        this.dbPassword = dbPassword;
        this.authUsers = authUsers;
        this.requireLogin = requireLogin;
        this.allowDemoCredentials = allowDemoCredentials;
        this.waterSource = waterSource;
    }

    /**
     * 启动时校验生产配置。
     */
    @PostConstruct
    public void check() {
        // 必须显式声明 dev/test profile 或 ALLOW_DEMO_CREDENTIALS=true 才允许演示凭据；
        // spring.profiles.default 不算显式声明，避免忘设 profile 时带着默认密钥上线。
        boolean explicitProfile = env.getActiveProfiles().length > 0;
        boolean demoAllowed = (explicitProfile && env.acceptsProfiles(Profiles.of("dev", "test")))
                || allowDemoCredentials;
        if (demoAllowed) {
            log.warn("开发/测试环境：允许使用演示凭据（切勿在生产环境设置 ALLOW_DEMO_CREDENTIALS）");
            return;
        }
        StringBuilder errors = new StringBuilder();
        if (jwtSecret == null || jwtSecret.isBlank() || DEMO_JWT_SECRET.equals(jwtSecret)) {
            errors.append("JWT_SECRET必须显式配置且不能使用演示值; ");
        }
        if (dbPassword == null || dbPassword.isBlank() || DEMO_DB_PASSWORD.equals(dbPassword)) {
            errors.append("DB_PASSWORD必须显式配置且不能使用演示值; ");
        }
        if (authUsers == null || authUsers.isBlank() || authUsers.contains(DEMO_AUTH_USERS)) {
            errors.append("AUTH_USERS必须显式配置且不能包含演示密码; ");
        }
        if (!requireLogin) {
            errors.append("生产环境禁止REQUIRE_LOGIN=false（X-User头降级可绕过认证）; ");
        }
        if ("mock".equalsIgnoreCase(waterSource == null ? "" : waterSource.trim())) {
            errors.append("生产环境禁止WATER_DATA_SOURCE=mock（返回随机假水位，防汛业务不可用）; ");
        }
        if (errors.length() > 0) {
            throw new IllegalStateException("生产配置校验失败：" + errors
                    + "本地开发请设置 SPRING_PROFILES_ACTIVE=dev；生产请通过环境变量注入上述配置");
        }
    }
}
