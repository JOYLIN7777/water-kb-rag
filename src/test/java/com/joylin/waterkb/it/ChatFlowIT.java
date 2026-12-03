package com.joylin.waterkb.it;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 会话链路集成测试。
 */
class ChatFlowIT extends AbstractIT {

    @Test
    void sessionCreateListClearAndDelete() {
        String token = loginAsAdmin();
        String sessionId = "it-" + UUID.randomUUID();

        assertEquals(200, exchange("/api/chat/sessions", HttpMethod.POST,
                Map.of("sessionId", sessionId, "title", "集成测试会话"), token)
                .getStatusCode().value(), "新建会话应成功");

        JsonNode sessions = exchange("/api/chat/sessions", HttpMethod.GET, null, token).getBody().path("data");
        assertTrue(hasSession(sessions, sessionId), "会话清单应包含新建会话");

        JsonNode history = exchange("/api/chat/history?sessionId=" + sessionId, HttpMethod.GET, null, token)
                .getBody().path("data");
        assertEquals(0, history.size(), "新会话历史应为空");

        assertEquals(200, exchange("/api/chat/history?sessionId=" + sessionId, HttpMethod.DELETE, null, token)
                .getStatusCode().value(), "清空会话应成功");

        assertEquals(200, exchange("/api/chat/sessions/" + sessionId, HttpMethod.DELETE, null, token)
                .getStatusCode().value(), "删除会话应成功");

        JsonNode after = exchange("/api/chat/sessions", HttpMethod.GET, null, token).getBody().path("data");
        assertFalse(hasSession(after, sessionId), "删除后清单不应包含该会话");
    }

    private boolean hasSession(JsonNode array, String sessionId) {
        for (JsonNode node : array) {
            if (sessionId.equals(node.path("id").asText())) {
                return true;
            }
        }
        return false;
    }
}
