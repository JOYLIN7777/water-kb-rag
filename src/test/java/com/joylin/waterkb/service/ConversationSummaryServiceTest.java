package com.joylin.waterkb.service;

import com.joylin.waterkb.config.RagProperties;
import com.joylin.waterkb.model.TreeNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

/**
 * 上下文压缩服务测试：本地折叠 / 缓存命中 / 关闭开关 / 失败降级。
 * 只测不依赖大模型的部分——LLM 摘要靠 mock Redis 缓存走通。
 */
class ConversationSummaryServiceTest {

    private RagProperties props;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> valueOps;
    private ModelRegistry modelRegistry;
    private ConversationSummaryService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        props = new RagProperties();
        props.setContextCompressionEnabled(true);
        redis = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        modelRegistry = mock(ModelRegistry.class);
        service = new ConversationSummaryService(props, redis, modelRegistry);
    }

    private TreeNode node(String role, String content) {
        return new TreeNode("n-" + role, "root", role, content, "2026-12-14T10:00:00",
                List.of(), null, null, List.of());
    }

    @Test
    @DisplayName("本地折叠：每轮压成一行，去掉图片占位符")
    void foldLocallyKeepsOneLinePerTurn() {
        List<TreeNode> nodes = List.of(
                node("user", "看这两张\uE000图"),
                node("assistant", "第一行结论\n第二行细节"));
        String folded = service.foldLocally(nodes);
        assertTrue(folded.contains("【此前对话摘要】"));
        assertTrue(folded.contains("用户：看这两张图"));            // 占位符已去掉
        assertTrue(folded.contains("助手：第一行结论 第二行细节"));  // 换行压成空格
        assertFalse(folded.contains("\uE000"));
    }

    @Test
    @DisplayName("本地折叠：跳过失败/中断的空回答")
    void foldLocallySkipsFailedAnswers() {
        List<TreeNode> nodes = List.of(
                node("user", "正常问题"),
                node("assistant", "（回答生成异常，请稍后重试）"),
                node("assistant", "（已停止生成，以上为已收到的部分）"));
        String folded = service.foldLocally(nodes);
        assertTrue(folded.contains("正常问题"));
        assertFalse(folded.contains("回答生成异常"));
        assertFalse(folded.contains("已停止生成"));
    }

    @Test
    @DisplayName("本地折叠：超长回答截断到 160 字")
    void foldLocallyTruncatesLongAnswer() {
        String longText = "结论".repeat(200);
        String folded = service.foldLocally(List.of(node("assistant", longText)));
        assertTrue(folded.contains("…"));
        assertTrue(folded.length() < 220);
    }

    @Test
    @DisplayName("开关关闭时不压缩，直接返回空")
    void disabledReturnsEmpty() {
        props.setContextCompressionEnabled(false);
        ConversationSummaryService.SummaryResult r =
                service.compress(List.of(node("user", "问题")), "s1");
        assertFalse(r.hasContent());
        assertEquals(0, r.compressed());
        verify(valueOps, never()).get(anyString());
    }

    @Test
    @DisplayName("缓存命中：直接返回缓存摘要，不调模型")
    void cacheHitSkipsModel() {
        // 新缓存格式：covered节点数|摘要正文
        when(valueOps.get(anyString())).thenReturn("2|【此前对话摘要】 cached");
        ConversationSummaryService.SummaryResult r =
                service.compress(List.of(node("user", "问题"), node("assistant", "答")), "s1");
        assertTrue(r.hasContent());
        assertEquals("【此前对话摘要】 cached", r.summary());
        assertEquals(2, r.compressed());
        verifyNoInteractions(modelRegistry);
    }

    @Test
    @DisplayName("会话级增量：缓存覆盖数小于当前时只压新增，复用旧摘要")
    void incrementalCacheReusesOldSummary() {
        // 缓存已覆盖 1 条，正文是旧摘要
        when(valueOps.get(anyString())).thenReturn("1|旧摘要");
        List<TreeNode> nodes = List.of(node("user", "旧问题"), node("assistant", "新回答"));
        ConversationSummaryService.SummaryResult r = service.compress(nodes, "s1");
        assertTrue(r.hasContent());
        assertTrue(r.summary().contains("旧摘要"), "应复用旧摘要，不丢历史");
        assertTrue(r.summary().contains("新回答"), "应包含新增消息");
        assertEquals(2, r.compressed());
    }

    @Test
    @DisplayName("空消息列表返回空结果")
    void emptyNodesReturnsEmpty() {
        ConversationSummaryService.SummaryResult r = service.compress(List.of(), "s1");
        assertFalse(r.hasContent());
        assertEquals(0, r.compressed());
    }

    @Test
    @DisplayName("短历史不需要提示用户（本地折叠即可，静默处理）")
    void shortHistoryNeedsNoUserHint() {
        List<TreeNode> shortNodes = List.of(node("user", "问题"), node("assistant", "回答"));
        assertFalse(service.needsModelSummary(shortNodes, "s1"));
    }

    @Test
    @DisplayName("缓存命中时不需要提示（不会重复调模型）")
    void cacheHitNeedsNoUserHint() {
        when(valueOps.get(anyString())).thenReturn("1|已有摘要");
        // 缓存已覆盖 1 条，当前也只有 1 条：命中，不提示
        List<TreeNode> nodes = List.of(node("assistant", "内容".repeat(2000)));
        assertFalse(service.needsModelSummary(nodes, "s1"));
    }

    @Test
    @DisplayName("关闭开关时不提示")
    void disabledNeedsNoUserHint() {
        props.setContextCompressionEnabled(false);
        List<TreeNode> longNodes = List.of(node("assistant", "内容".repeat(2000)));
        assertFalse(service.needsModelSummary(longNodes, "s1"));
    }
}
