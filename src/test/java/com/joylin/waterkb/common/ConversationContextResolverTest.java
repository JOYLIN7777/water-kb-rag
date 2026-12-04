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

    @Test
    void recognizesEllipticalFollowUps() {
        assertTrue(ConversationContextResolver.isEllipticalFollowUp("怎么对接？"));
        assertTrue(ConversationContextResolver.isEllipticalFollowUp("有什么用"));
        assertTrue(ConversationContextResolver.isEllipticalFollowUp("具体呢"));
        assertTrue(ConversationContextResolver.isEllipticalFollowUp("如何配置"));
    }

    @Test
    void doesNotTreatFullQuestionsAsElliptical() {
        assertFalse(ConversationContextResolver.isEllipticalFollowUp(
                "语音服务调用接口文档有什么接口？有什么用？怎么对接？"));
        assertFalse(ConversationContextResolver.isEllipticalFollowUp("汛限水位是多少"));
        assertFalse(ConversationContextResolver.isEllipticalFollowUp(null));
    }

    @Test
    void augmentsEllipticalQueryWithPreviousTopic() {
        String history = "用户：语音服务调用接口文档有什么接口？\n助手：包含登录授权与语音识别接口。\n";
        assertEquals("语音服务调用接口文档有什么接口？ 怎么对接？",
                ConversationContextResolver.augmentQuery("怎么对接？", history));
    }

    @Test
    void augmentKeepsOriginalWhenNoHistory() {
        assertEquals("怎么对接？", ConversationContextResolver.augmentQuery("怎么对接？", null));
        assertEquals("怎么对接？", ConversationContextResolver.augmentQuery("怎么对接？", "（无）"));
    }

    @Test
    void lastUserTopicReturnsLatestUserLine() {
        String history = "用户：第一个问题\n助手：回答\n用户：第二个问题\n助手：回答2\n";
        assertEquals("第二个问题", ConversationContextResolver.lastUserTopic(history));
        assertNull(ConversationContextResolver.lastUserTopic(null));
    }
}
