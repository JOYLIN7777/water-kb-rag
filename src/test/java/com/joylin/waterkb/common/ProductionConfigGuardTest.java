package com.joylin.waterkb.common;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.DisplayName;

/**
 * 生产配置守卫：默认拒绝演示凭据，只有显式 dev/test 才放行。
 */
class ProductionConfigGuardTest {

    @DisplayName("默认profile使用演示凭据应拒绝启动")
    @Test
    void defaultProfileWithDemoCredentialsIsRejected() {
        ProductionConfigGuard guard = new ProductionConfigGuard(
                new MockEnvironment(),          // 未声明任何 profile
                "water-kb-rag-dev-secret-change-in-prod", "rag123",
                "admin|Admin@123456|admin", true, false, "jdbc");
        assertThrows(IllegalStateException.class, guard::check);
    }

    @DisplayName("devprofile允许演示凭据")
    @Test
    void devProfileAllowsDemoCredentials() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("dev");
        ProductionConfigGuard guard = new ProductionConfigGuard(env,
                "water-kb-rag-dev-secret-change-in-prod", "rag123",
                "admin|Admin@123456|admin", true, false, "jdbc");
        assertDoesNotThrow(guard::check);
    }

    @DisplayName("生产配置齐全应通过")
    @Test
    void completeProductionConfigPasses() {
        ProductionConfigGuard guard = new ProductionConfigGuard(
                new MockEnvironment(), "a-strong-random-secret-value", "StrongDb@2026",
                "admin|Str0ng@Pass|admin", true, false, "jdbc");
        assertDoesNotThrow(guard::check);
    }

    @DisplayName("生产环境禁止mock水情数据")
    @Test
    void productionRejectsMockWaterSource() {
        ProductionConfigGuard guard = new ProductionConfigGuard(
                new MockEnvironment(), "a-strong-random-secret-value", "StrongDb@2026",
                "admin|Str0ng@Pass|admin", true, false, "mock");
        assertThrows(IllegalStateException.class, guard::check);
    }

    @DisplayName("生产环境禁止关闭登录校验")
    @Test
    void productionRejectsLoginDisabled() {
        ProductionConfigGuard guard = new ProductionConfigGuard(
                new MockEnvironment(), "a-strong-random-secret-value", "StrongDb@2026",
                "admin|Str0ng@Pass|admin", false, false, "jdbc");
        assertThrows(IllegalStateException.class, guard::check);
    }
}
