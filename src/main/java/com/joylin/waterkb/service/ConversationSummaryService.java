package com.joylin.waterkb.service;

import com.joylin.waterkb.config.RagProperties;
import com.joylin.waterkb.model.TreeNode;
import com.joylin.waterkb.security.UserContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 长对话上下文压缩。
 *
 * 只负责把「即将被历史预算截断的旧消息」变成一段摘要，不改动消息树：
 * Redis 里的完整历史、前端消息列表、分支/回退全部保持原样，
 * 压缩结果只注入本轮送模型的 prompt，并缓存起来供后续轮次复用。
 *
 * 三级策略（成本递增）：
 * 1. 本地折叠：把每轮助手回答压成一行要点（零成本）；
 * 2. LLM 摘要：本地折叠后仍超预算才调模型，生成结构化摘要；
 * 3. 降级：摘要失败/超时就返回空，由调用方走原有的硬截断。
 */
@Service
public class ConversationSummaryService {

    private static final Logger log = LoggerFactory.getLogger(ConversationSummaryService.class);

    /** 摘要缓存 key 前缀：租户:账号:会话:覆盖到的最后节点id */
    private static final String PREFIX = "water:rag:summary:";

    private final RagProperties props;
    private final StringRedisTemplate redis;
    private final ModelRegistry modelRegistry;

    public ConversationSummaryService(RagProperties props, StringRedisTemplate redis,
                                      ModelRegistry modelRegistry) {
        this.props = props;
        this.redis = redis;
        this.modelRegistry = modelRegistry;
    }

    /**
     * 压缩结果。
     *
     * @param summary      注入 prompt 的摘要文本（空串表示没压成）
     * @param compressed   被摘要覆盖的消息条数
     * @param localOnly    是否只做了本地折叠（true 表示没调大模型）
     */
    public record SummaryResult(String summary, int compressed, boolean localOnly) {
        public boolean hasContent() {
            return summary != null && !summary.isEmpty();
        }

        public static final SummaryResult EMPTY = new SummaryResult("", 0, true);
    }

    /**
     * 对旧消息做压缩。
     *
     * @param nodes       被历史预算截断的旧消息（按时间正序）
     * @param sessionId   会话 id
     * @param anchorNode  这批消息里最后一个节点 id，作为缓存键的一部分
     */
    public SummaryResult compress(List<TreeNode> nodes, String sessionId, String anchorNode) {
        if (!props.isContextCompressionEnabled() || nodes == null || nodes.isEmpty()) {
            return SummaryResult.EMPTY;
        }
        // 先查缓存：同一批旧消息不再重复调模型
        String key = cacheKey(sessionId, anchorNode);
        try {
            String cached = redis.opsForValue().get(key);
            if (cached != null && !cached.isEmpty()) {
                log.debug("摘要缓存命中：{} 覆盖 {} 条", key, nodes.size());
                return new SummaryResult(cached, nodes.size(), false);
            }
        } catch (Exception e) {
            log.warn("读取摘要缓存失败，忽略缓存继续压缩：{}", e.getMessage());
        }

        // 第一级：本地折叠。先把每轮压缩到单行，一般就能省掉大半字符
        String folded = foldLocally(nodes);
        int budget = Math.max(400, (int) (props.getContextCompressionThreshold() * 1200));
        if (folded.length() <= budget) {
            // 本地折叠就够，不必花钱调模型；也缓存起来避免反复折叠
            cache(key, folded);
            return new SummaryResult(folded, nodes.size(), true);
        }
        // 折叠后仍超预算才真正需要大模型摘要——这是会卡住几秒、值得提示用户的那种压缩

        // 第二级：LLM 摘要。超时/失败一律降级为本地折叠结果，绝不阻塞问答
        try {
            String summary = summarizeByModel(folded);
            if (summary != null && !summary.isBlank()) {
                cache(key, summary);
                return new SummaryResult(summary, nodes.size(), false);
            }
        } catch (Exception e) {
            log.warn("上下文摘要失败，降级为本地折叠：{}", e.getMessage());
        }
        cache(key, folded);
        return new SummaryResult(folded, nodes.size(), true);
    }

    /**
     * 本轮是否会出现"值得提示用户的耗时压缩"（要调大模型摘要）。
     * 用于压缩前给前端发提示：本地折叠是毫秒级的，静默处理即可，不打扰用户。
     * 已有缓存摘要时也不提示（命中缓存不会再调模型）。
     *
     * @param nodes 即将被压缩的旧消息
     */
    public boolean needsModelSummary(List<TreeNode> nodes, String sessionId, String anchorNode) {
        if (!props.isContextCompressionEnabled() || nodes == null || nodes.isEmpty()) {
            return false;
        }
        // 命中缓存 = 不会调模型，无需提示
        try {
            String cached = redis.opsForValue().get(cacheKey(sessionId, anchorNode));
            if (cached != null && !cached.isEmpty()) {
                return false;
            }
        } catch (Exception e) {
            // 缓存读取失败就按需要压缩处理，保守提示
            return true;
        }
        String folded = foldLocally(nodes);
        int budget = Math.max(400, (int) (props.getContextCompressionThreshold() * 1200));
        return folded.length() > budget;
    }

    /** 本地折叠：一轮压缩成一行，保留角色、问题与回答首句，丢掉过程性文字 */
    String foldLocally(List<TreeNode> nodes) {
        StringBuilder sb = new StringBuilder("【此前对话摘要】\n");
        for (TreeNode n : nodes) {
            String text = n.content() == null ? "" : n.content().replace("\uE000", "").trim();
            if (text.isEmpty()) {
                continue;
            }
            // 回答里常见的失败/降级模板句没有信息量，直接跳过
            if (!"user".equals(n.role()) && (text.startsWith("（回答生成异常")
                    || text.startsWith("（已停止生成") || text.startsWith("（模型异常"))) {
                continue;
            }
            // 一行最多 160 字：足够保留问题与结论，又不让摘要本身撑爆上下文
            if (text.length() > 160) {
                text = text.substring(0, 160) + "…";
            }
            text = text.replace('\n', ' ');
            sb.append("user".equals(n.role()) ? "用户" : "助手").append("：").append(text).append('\n');
        }
        return sb.toString();
    }

    /** 摘要 prompt：要求保留数字、文档名、结论，禁止臆造 */
    private String summarizeByModel(String folded) {
        ChatClient client = modelRegistry.currentChatClient();
        if (client == null) {
            return null;
        }
        CompletableFuture<String> future = CompletableFuture.supplyAsync(() ->
                client.prompt()
                        .system("你是对话摘要助手。把下面的历史对话压缩成简洁摘要，" +
                                "保留：讨论主题、涉及的水利文档名、关键数值与结论、尚未完成的事项。" +
                                "要求：用中文分条陈述，不要臆造原文没有的信息，总长度不超过 1200 字。")
                        .user(folded)
                        .call().content());
        try {
            return future.get(props.getContextCompressionTimeoutMs(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new RuntimeException("摘要调用超时", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("摘要调用被中断", e);
        } catch (Exception e) {
            throw new RuntimeException("摘要调用失败", e);
        }
    }

    private String cacheKey(String sessionId, String anchorNode) {
        UserContext.CurrentUser u = UserContext.get();
        String tenant = normalize(u.tenantId());
        String user = normalize(u.userId());
        return PREFIX + tenant + ":" + user + ":" + sessionId + ":" + (anchorNode == null ? "root" : anchorNode);
    }

    private static String normalize(String s) {
        return s == null || s.isBlank() ? "default" : s.trim();
    }

    private void cache(String key, String value) {
        try {
            int ttl = props.getHistoryTtlHours();
            if (ttl > 0) {
                redis.opsForValue().set(key, value, Duration.ofHours(ttl));
            } else {
                redis.opsForValue().set(key, value);
            }
        } catch (Exception e) {
            log.warn("写入摘要缓存失败（不影响本轮）：{}", e.getMessage());
        }
    }
}
