package com.joylin.waterkb.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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

    @Test
    void chatStreamEmitsExpectedEvents() throws Exception {
        String token = loginAsAdmin();
        String sessionId = "it-sse-" + UUID.randomUUID();
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url("/api/chat/stream")))
                .timeout(Duration.ofSeconds(120))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"sessionId\":\"" + sessionId + "\",\"question\":\"水库调度有哪些要求\"}"))
                .build();
        HttpResponse<Stream<String>> response = client.send(request, HttpResponse.BodyHandlers.ofLines());
        assertEquals(200, response.statusCode());
        String raw;
        try (Stream<String> body = response.body()) {
            raw = body.limit(2000).collect(Collectors.joining("\n"));
        }

        String sources = dataOf(raw, "sources");
        assertNotNull(sources, "必须发送 sources 事件");
        ObjectMapper mapper = new ObjectMapper();
        assertTrue(mapper.readTree(sources).isArray(), "sources 载荷应可解析为 JSON 数组：" + sources);

        assertNotNull(dataOf(raw, "message"), "必须发送 message 事件");

        String done = dataOf(raw, "done");
        assertNotNull(done, "必须以 done 事件结束");
        assertTrue(mapper.readTree(done).path("done").asBoolean(), "done 载荷必须标记 done=true");
    }

    private static String dataOf(String raw, String event) {
        for (String block : raw.split("\n\n")) {
            if (block.contains("event:" + event) || block.contains("event: " + event)) {
                int i = block.indexOf("data:");
                if (i >= 0) {
                    return block.substring(i + 5).trim();
                }
            }
        }
        return null;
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
