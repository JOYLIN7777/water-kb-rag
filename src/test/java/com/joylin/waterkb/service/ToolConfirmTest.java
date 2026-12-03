package com.joylin.waterkb.service;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.*;
import com.joylin.waterkb.service.RagChatService;
import org.junit.jupiter.api.DisplayName;

/**
 * 工具确认追问识别：用户答"需要"时补一条强指令，让模型接着上一轮的工具提议直接调用。
 * 方法是私有的，用反射验证——不动可见性，避免为测试把内部逻辑暴露成 public。
 */
class ToolConfirmTest {

    private String directive(String question, String history) throws Exception {
        Method m = RagChatService.class.getDeclaredMethod("toolConfirmDirective", String.class, String.class);
        m.setAccessible(true);
        // 用 Unsafe 绕过实例构造：该方法不依赖任何字段，只是纯函数
        sun.misc.Unsafe unsafe;
        java.lang.reflect.Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        unsafe = (sun.misc.Unsafe) f.get(null);
        RagChatService svc = (RagChatService) unsafe.allocateInstance(RagChatService.class);
        return (String) m.invoke(svc, question, history);
    }

    @DisplayName("用户答需要且上文提议过工具则注入强指令")
    @Test
    void confirmedFollowUpInjectsDirective() throws Exception {
        String history = "用户：现在水位多少？\n助手：如需确认大王滩水库当前水位，我可为您查询真实水情数据。是否需要？\n";
        String d = directive("需要", history);
        assertNotNull(d, "应识别为工具确认");
        assertTrue(d.contains("固定站点"), "应引导优先固定SQL真实工具");
        assertTrue(d.contains("大王滩水库"), "应从历史提取站点");
        assertTrue(d.contains("禁止编造"), "必须禁止编造数据");
    }

    @DisplayName("肯定句变体也能识别")
    @Test
    void affirmativeVariantsAreRecognized() throws Exception {
        String history = "助手：是否需要我调用实时水情查询工具？\n";
        assertNotNull(directive("好的", history), "好的=确认");
        assertNotNull(directive("查一下", history), "查一下=确认");
        assertNotNull(directive("请调用", history), "请调用=确认");
    }

    @DisplayName("普通追问或未提议工具不注入")
    @Test
    void normalFollowUpDoesNotInject() throws Exception {
        String history = "助手：是否需要我调用实时水情查询工具？\n";
        assertNull(directive("闸门有哪些？", history), "非肯定句不注入");
        assertNull(directive("需要", "用户：你好\n助手：你好\n"), "上文没提工具不注入");
        assertNull(directive("需要", ""), "无历史不注入");
    }
}
