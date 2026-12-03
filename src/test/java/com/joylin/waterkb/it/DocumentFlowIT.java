package com.joylin.waterkb.it;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文档上传链路集成测试。
 */
@EnabledIfEnvironmentVariable(named = "RUN_DOC_IT", matches = "true")
class DocumentFlowIT extends AbstractIT {

    @Test
    void uploadedDocumentIsListedAndDeletable() {
        String token = loginAsAdmin();
        String fileName = "it-" + UUID.randomUUID() + ".md";
        String content = "# 集成测试文档\n\n本文件用于验证上传、切片、查询与删除链路。";

        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ByteArrayResource(content.getBytes(StandardCharsets.UTF_8)) {
            @Override
            public String getFilename() {
                return fileName;
            }
        });
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        ResponseEntity<JsonNode> upload = rest.postForEntity(url("/api/docs/upload"),
                new HttpEntity<>(form, headers), JsonNode.class);
        assertEquals(200, upload.getStatusCode().value(), "上传应成功");

        JsonNode list = exchange("/api/docs/list", HttpMethod.GET, null, token).getBody();
        assertTrue(containsFile(list.path("data"), fileName), "清单应包含刚上传的文档");

        JsonNode chunks = exchange("/api/docs/chunks?fileName=" + fileName, HttpMethod.GET, null, token).getBody();
        assertTrue(chunks.path("data").path("total").asInt() > 0, "应能查到分片");

        assertEquals(200, exchange("/api/docs?fileName=" + fileName, HttpMethod.DELETE, null, token)
                .getStatusCode().value(), "删除应成功");

        JsonNode after = exchange("/api/docs/list", HttpMethod.GET, null, token).getBody();
        assertFalse(containsFile(after.path("data"), fileName), "删除后清单不应包含该文档");
    }

    private boolean containsFile(JsonNode array, String fileName) {
        for (JsonNode node : array) {
            if (fileName.equals(node.path("fileName").asText())) {
                return true;
            }
        }
        return false;
    }
}
