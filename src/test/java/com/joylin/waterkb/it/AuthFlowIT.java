package com.joylin.waterkb.it;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * 认证链路集成测试。
 */
class AuthFlowIT extends AbstractIT {

    @Test
    void 登录刷新轮换与登出失效() {
        ResponseEntity<JsonNode> login = rest.postForEntity(url("/api/auth/login"),
                Map.of("username", "admin", "password", "Admin@123456"), JsonNode.class);
        assertEquals(200, login.getStatusCode().value());
        String access1 = login.getBody().path("data").path("accessToken").asText();
        String refresh1 = login.getBody().path("data").path("refreshToken").asText();
        assertFalse(access1.isBlank(), "登录应返回 accessToken");
        assertFalse(refresh1.isBlank(), "登录应返回 refreshToken");

        JsonNode me = exchange("/api/auth/me", HttpMethod.GET, null, access1).getBody();
        assertEquals("admin", me.path("data").path("user").asText());

        JsonNode refreshed = exchange("/api/auth/refresh", HttpMethod.POST,
                Map.of("refreshToken", refresh1), null).getBody();
        String access2 = refreshed.path("data").path("accessToken").asText();
        assertFalse(access2.isBlank(), "刷新应返回新的 accessToken");

        assertEquals(401, exchange("/api/auth/refresh", HttpMethod.POST,
                Map.of("refreshToken", refresh1), null).getStatusCode().value(),
                "旧 refresh 令牌应失效");

        assertEquals(401, rest.postForEntity(url("/api/auth/login"),
                Map.of("username", "admin", "password", "wrong-password"), JsonNode.class)
                .getStatusCode().value(), "错误密码应返回 401");

        assertEquals(200, exchange("/api/auth/logout", HttpMethod.POST, Map.of(), access2)
                .getStatusCode().value());
        assertEquals(401, exchange("/api/auth/me", HttpMethod.GET, null, access2)
                .getStatusCode().value(), "登出后原 access 令牌应失效");
    }

    @Test
    void 未登录访问受保护接口返回401() {
        assertEquals(401, exchange("/api/chat/sessions", HttpMethod.GET, null, null)
                .getStatusCode().value());
    }
}
