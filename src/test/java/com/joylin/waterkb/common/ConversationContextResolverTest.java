package com.joylin.waterkb.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 多轮上下文消解：简短确认必须用上一轮议题改写，否则 RAG 检索必空 */
class ConversationContextResolverTest {

    @Test
    void recognizesBareConfirmations() {
        assertTrue(ConversationContextResolver.isBareConfirmation("需要"));
        assertTrue(ConversationContextResolver.isBareConfirmation("好的！"));
        assertTrue(ConversationContextResolver.isBareConfirmation("继续"));
        assertTrue(ConversationContextResolver.isBareConfirmation("展开"));
        assertTrue(ConversationContextResolver.isBareConfirmation("OK"));
    }

    @Test
    void doesNotTreatRealQuestionsAsConfirmation() {
        assertFalse(ConversationContextResolver.isBareConfirmation("汛限水位是多少？"));
        assertFalse(ConversationContextResolver.isBareConfirmation("需要查询哪些文档"));
        assertFalse(ConversationContextResolver.isBareConfirmation(""));
        assertFalse(ConversationContextResolver.isBareConfirmation(null));
    }

    @Test
    void rewritesUsingLastAssistantProposal() {
        String history = "用户：汛限水位是怎么确定的？\n"
                + "助手：汛限水位由防汛部门批复确定。是否需要我生成一份调度方案？\n";
        String query = ConversationContextResolver.rewriteQuery("需要", history);
        assertEquals("是否需要我生成一份调度方案", query);
    }

    @Test
    void fallsBackToLastUserQuestionWhenNoProposal() {
        String history = "用户：大坝安全监测有哪些指标？\n助手：主要有渗流、位移等。\n";
        String query = ConversationContextResolver.rewriteQuery("展开", history);
        assertEquals("大坝安全监测有哪些指标？", query);
    }

    @Test
    void keepsOriginalQuestionWhenNoHistory() {
        assertEquals("需要", ConversationContextResolver.rewriteQuery("需要", "（无）"));
        assertEquals("需要", ConversationContextResolver.rewriteQuery("需要", null));
    }
}
