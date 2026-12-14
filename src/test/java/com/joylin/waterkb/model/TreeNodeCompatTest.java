package com.joylin.waterkb.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 消息节点序列化兼容测试。
 * Redis 里存量的旧节点 JSON 没有 images 字段，新增字段后必须仍能反序列化，
 * 否则老会话一刷新就整条消息读不出来。
 */
class TreeNodeCompatTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void 旧节点缺images字段时反序列化为空列表() throws Exception {
        String old = "{\"id\":\"n1\",\"parentId\":\"root\",\"role\":\"user\",\"content\":\"你好\","
                + "\"ts\":\"2026-12-14T10:00:00\",\"sources\":[],\"branch\":null,\"usage\":null}";
        TreeNode node = mapper.readValue(old, TreeNode.class);
        assertEquals("n1", node.id());
        assertEquals("你好", node.content());
        assertNotNull(node.images());
        assertTrue(node.images().isEmpty());
    }

    @Test
    void 新节点带images字段可完整往返() throws Exception {
        TreeNode node = new TreeNode("n2", "n1", "user", "看这两张\uE000图\uE000",
                "2026-12-14T10:01:00", null, null, null, java.util.List.of("a.png", "b.jpg"));
        String json = mapper.writeValueAsString(node);
        TreeNode back = mapper.readValue(json, TreeNode.class);
        assertEquals(2, back.images().size());
        assertEquals("a.png", back.images().get(0));
        assertEquals("看这两张\uE000图\uE000", back.content());
    }
}
