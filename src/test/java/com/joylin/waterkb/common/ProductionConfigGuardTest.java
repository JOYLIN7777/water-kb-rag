package com.joylin.waterkb.common;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 生产配置守卫：默认拒绝演示凭据，只有显式 dev/test 才放行。
 */
class ProductionConfigGuardTest {

    @Test
    void 默认profile使用演示凭据应拒绝启动() {
        ProductionConfigGuard guard = new ProductionConfigGuard(
                new MockEnvironment(),          // 未声明任何 profile
                "water-kb-rag-dev-secret-change-in-prod", "rag123",
                "admin|Admin@123456|admin", true, false, "jdbc");
        assertThrows(IllegalStateException.class, guard::check);
    }

    @Test
    void devprofile允许演示凭据() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("dev");
        ProductionConfigGuard guard = new ProductionConfigGuard(env,
                "water-kb-rag-dev-secret-change-in-prod", "rag123",
                "admin|Admin@123456|admin", true, false, "jdbc");
        assertDoesNotThrow(guard::check);
    }

    @Test
    void 生产配置齐全应通过() {
        ProductionConfigGuard guard = new ProductionConfigGuard(
                new MockEnvironment(), "a-strong-random-secret-value", "StrongDb@2026",
                "admin|Str0ng@Pass|admin", true, false, "jdbc");
        assertDoesNotThrow(guard::check);
    }

    @Test
    void 生产环境禁止mock水情数据() {
        ProductionConfigGuard guard = new ProductionConfigGuard(
                new MockEnvironment(), "a-strong-random-secret-value", "StrongDb@2026",
                "admin|Str0ng@Pass|admin", true, false, "mock");
        assertThrows(IllegalStateException.class, guard::check);
    }

    @Test
    void 生产环境禁止关闭登录校验() {
        ProductionConfigGuard guard = new ProductionConfigGuard(
                new MockEnvironment(), "a-strong-random-secret-value", "StrongDb@2026",
                "admin|Str0ng@Pass|admin", false, false, "jdbc");
        assertThrows(IllegalStateException.class, guard::check);
    }
}
