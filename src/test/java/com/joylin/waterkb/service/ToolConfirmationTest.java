package com.joylin.waterkb.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import org.junit.jupiter.api.DisplayName;

/**
 * 用户答「需要」后的引导：只做权限提示，不再由后端执行任何工具，
 * 更不允许注入模拟数据（模拟数据工具已移除）。
 */
class ToolConfirmationTest {

    private static String apply(RagChatService svc, String question, String history) throws Exception {
        Method m = RagChatService.class.getDeclaredMethod(
                "applyToolConfirmation", String.class, String.class, String.class);
        m.setAccessible(true);
        return (String) m.invoke(svc, "基础提示", question, history);
    }

    private static RagChatService service(ToolPermissionRegistry reg) {
        // 只用到权限依赖，其余构造参数传 null
        return new RagChatService(null, null, null, reg, null, null, null, null,
                new ObjectMapper(), null, null, (ChatRetrievalService) null, (ChatWindowService) null,
                (ChatSuggestionService) null);
    }

    @DisplayName("确认后不再注入模拟数据")
    @Test
    void confirmationStopsMockInjection() throws Exception {
        ToolPermissionRegistry reg = mock(ToolPermissionRegistry.class);
        when(reg.denyReason(anyString())).thenReturn(null);
        String prompt = apply(service(reg), "需要",
                "助手：是否需要我调用实时水情查询工具查询大王滩水库？\n用户：大王滩水库\n");
        assertFalse(prompt.contains("实时水情工具已执行"), "不得声称后端已执行并注入数据");
        assertFalse(prompt.contains("12.35"), "不得出现任何模拟数值");
        assertTrue(prompt.contains("禁止编造"), "指令必须明令禁止编造数据");
    }

    @DisplayName("确认后仍引导模型走真实工具")
    @Test
    void confirmationGuidesToRealTool() throws Exception {
        ToolPermissionRegistry reg = mock(ToolPermissionRegistry.class);
        when(reg.denyReason(anyString())).thenReturn(null);
        String prompt = apply(service(reg), "需要",
                "助手：是否需要查询大王滩水库实时水位？\n");
        assertTrue(prompt.contains("用户已确认"), "应保留确认指令引导模型调用真实工具");
        assertTrue(prompt.contains("固定站点"), "应优先固定SQL工具");
        assertTrue(prompt.contains("禁止编造"), "必须禁止编造");
    }

    @DisplayName("无权限时不泄露技术细节")
    @Test
    void noPermissionDoesNotLeakDetails() throws Exception {
        ToolPermissionRegistry reg = mock(ToolPermissionRegistry.class);
        when(reg.denyReason(anyString())).thenReturn("缺少 chat:use（内部原因）");
        String prompt = apply(service(reg), "需要",
                "助手：是否需要我调用实时水情查询工具查询大王滩水库？\n");
        assertTrue(prompt.contains("工具权限提示"), prompt);
        assertTrue(prompt.contains("没有实时水情查询权限"), prompt);
        assertFalse(prompt.contains("chat:use"), prompt);
    }

    @DisplayName("非确认短句不触发工具")
    @Test
    void nonConfirmationDoesNotTriggerTool() throws Exception {
        ToolPermissionRegistry reg = mock(ToolPermissionRegistry.class);
        String prompt = apply(service(reg), "你好",
                "助手：是否需要我调用实时水情查询工具查询大王滩水库？\n");
        assertEquals("基础提示", prompt);
    }
}
