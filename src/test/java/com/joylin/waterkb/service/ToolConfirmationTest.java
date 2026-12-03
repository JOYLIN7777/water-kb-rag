package com.joylin.waterkb.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 用户确认查询后的提示词引导。
 */
class ToolConfirmationTest {

    private static String apply(ChatPromptBuilder builder, String question, String history) {
        return builder.applyToolConfirmation("基础提示", question, history);
    }

    private static ChatPromptBuilder builder(ToolPermissionRegistry reg) {
        return new ChatPromptBuilder(reg, null, null);
    }

    @DisplayName("确认后不再注入模拟数据")
    @Test
    void confirmationStopsMockInjection() {
        ToolPermissionRegistry reg = mock(ToolPermissionRegistry.class);
        when(reg.denyReason(anyString())).thenReturn(null);
        String prompt = apply(builder(reg), "需要",
                "助手：是否需要我调用实时水情查询工具查询大王滩水库？\n用户：大王滩水库\n");
        assertFalse(prompt.contains("实时水情工具已执行"), "不得声称后端已执行并注入数据");
        assertFalse(prompt.contains("12.35"), "不得出现任何模拟数值");
        assertTrue(prompt.contains("禁止编造"), "指令必须明令禁止编造数据");
    }

    @DisplayName("确认后仍引导模型走真实工具")
    @Test
    void confirmationGuidesToRealTool() {
        ToolPermissionRegistry reg = mock(ToolPermissionRegistry.class);
        when(reg.denyReason(anyString())).thenReturn(null);
        String prompt = apply(builder(reg), "需要", "助手：是否需要查询大王滩水库实时水位？\n");
        assertTrue(prompt.contains("用户已确认"), "应保留确认指令引导模型调用真实工具");
        assertTrue(prompt.contains("固定站点"), "应优先固定SQL工具");
        assertTrue(prompt.contains("禁止编造"), "必须禁止编造");
    }

    @DisplayName("无权限时不泄露技术细节")
    @Test
    void noPermissionDoesNotLeakDetails() {
        ToolPermissionRegistry reg = mock(ToolPermissionRegistry.class);
        when(reg.denyReason(anyString())).thenReturn("缺少 chat:use（内部原因）");
        String prompt = apply(builder(reg), "需要", "助手：是否需要我调用实时水情查询工具查询大王滩水库？\n");
        assertTrue(prompt.contains("工具权限提示"), prompt);
        assertTrue(prompt.contains("没有实时水情查询权限"), prompt);
        assertFalse(prompt.contains("chat:use"), prompt);
    }

    @DisplayName("非确认短句不触发工具")
    @Test
    void nonConfirmationDoesNotTriggerTool() {
        ToolPermissionRegistry reg = mock(ToolPermissionRegistry.class);
        String prompt = apply(builder(reg), "你好", "助手：是否需要我调用实时水情查询工具查询大王滩水库？\n");
        assertEquals("基础提示", prompt);
    }
}
