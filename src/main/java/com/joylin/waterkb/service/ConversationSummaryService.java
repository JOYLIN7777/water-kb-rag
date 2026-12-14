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

    /** 摘要缓存 key 前缀：租户:账号:会话（会话级，不再带节点 id，避免每轮缓存失效） */
    private static final String PREFIX = "water:rag:summary:";

    /** 缓存值分隔符：covered节点数|摘要正文（正文里可能含 |，只按第一个分割） */
    private static final String CACHE_SEP = "|";

    /** 缓存值：已覆盖的节点数 */
    private record CachedSummary(int covered, String text) {
    }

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
     * 对旧消息做压缩（会话级增量）。
     *
     * 缓存按会话保存「已摘要到第几条 + 摘要正文」。新消息进来时只对增量部分折叠/摘要，
     * 不再每轮把全部旧历史重压一遍——这是"每次提问都压缩"的根因。
     *
     * @param nodes     当前被历史预算截断的旧消息（按时间正序）
     * @param sessionId 会话 id
     */
    public SummaryResult compress(List<TreeNode> nodes, String sessionId) {
        if (!props.isContextCompressionEnabled() || nodes == null || nodes.isEmpty()) {
            return SummaryResult.EMPTY;
        }
        // key 带当前分支链头 id（最早一条）：同一分支内稳定，rewind/切分支后链头变化即失效，
        // 避免拿上一分支的摘要套到新分支（covered 只是条数，识别不出内容变化）。
        // 不能用链尾 id——那会每轮变化，退化成"每轮重压"。
        String key = cacheKey(sessionId, nodes.get(0).id());
        CachedSummary cached = readCache(key);
        // 缓存已覆盖当前全部旧消息：直接复用，本轮零开销
        if (cached != null && cached.covered() >= nodes.size()) {
            log.debug("摘要缓存命中：会话={} 已覆盖 {} 条", sessionId, cached.covered());
            return new SummaryResult(cached.text(), cached.covered(), true);
        }

        int start = cached == null ? 0 : Math.min(cached.covered(), nodes.size());
        List<TreeNode> fresh = nodes.subList(start, nodes.size());
        // 增量先本地折叠（毫秒级、零成本），再和旧摘要拼接
        String folded = foldLocally(fresh);
        String merged = cached == null || cached.text().isEmpty()
                ? folded
                : cached.text() + "\n" + folded;
        int budget = maxSummaryChars();

        boolean usedModel = false;
        if (merged.length() > budget) {
            // 拼接后超预算：调模型把整段压成一条结构化摘要（会话级，一次覆盖全部）
            try {
                String summary = summarizeByModel(merged);
                if (summary != null && !summary.isBlank()) {
                    merged = summary;
                    usedModel = true;
                }
            } catch (Exception e) {
                log.warn("上下文摘要失败，降级为本地折叠：{}", e.getMessage());
            }
        }
        cache(key, new CachedSummary(nodes.size(), merged));
        return new SummaryResult(merged, nodes.size(), !usedModel);
    }

    private int maxSummaryChars() {
        return Math.max(400, (int) (props.getContextCompressionThreshold() * 1200));
    }

    private CachedSummary readCache(String key) {
        try {
            String raw = redis.opsForValue().get(key);
            if (raw == null || raw.isEmpty()) {
                return null;
            }
            int sep = raw.indexOf(CACHE_SEP);
            if (sep <= 0) {
                return null;
            }
            int covered = Integer.parseInt(raw.substring(0, sep));
            return new CachedSummary(covered, raw.substring(sep + 1));
        } catch (Exception e) {
            log.warn("读取摘要缓存失败，忽略缓存重新压缩：{}", e.getMessage());
            return null;
        }
    }

    /**
     * 本轮是否会出现"值得提示用户的耗时压缩"（要调大模型摘要）。
     * 用于压缩前给前端发提示：本地折叠是毫秒级的，静默处理即可，不打扰用户。
     * 缓存已覆盖全部旧消息、或增量折叠后仍不超预算，都不提示。
     *
     * @param nodes 当前将被压缩的旧消息
     */
    public boolean needsModelSummary(List<TreeNode> nodes, String sessionId) {
        if (!props.isContextCompressionEnabled() || nodes == null || nodes.isEmpty()) {
            return false;
        }
        CachedSummary cached = readCache(cacheKey(sessionId, nodes.get(0).id()));
        if (cached != null && cached.covered() >= nodes.size()) {
            return false;   // 命中缓存，不会调模型
        }
        int start = cached == null ? 0 : Math.min(cached.covered(), nodes.size());
        String folded = foldLocally(nodes.subList(start, nodes.size()));
        String merged = cached == null || cached.text().isEmpty() ? folded : cached.text() + "\n" + folded;
        return merged.length() > maxSummaryChars();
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

    private String cacheKey(String sessionId, String branchHeadId) {
        UserContext.CurrentUser u = UserContext.get();
        String tenant = normalize(u.tenantId());
        String user = normalize(u.userId());
        return PREFIX + tenant + ":" + user + ":" + sessionId + ":"
                + (branchHeadId == null ? "root" : branchHeadId);
    }

    private static String normalize(String s) {
        return s == null || s.isBlank() ? "default" : s.trim();
    }

    private void cache(String key, CachedSummary value) {
        try {
            String raw = value.covered() + CACHE_SEP + value.text();
            int ttl = props.getHistoryTtlHours();
            if (ttl > 0) {
                redis.opsForValue().set(key, raw, Duration.ofHours(ttl));
            } else {
                redis.opsForValue().set(key, raw);
            }
        } catch (Exception e) {
            log.warn("写入摘要缓存失败（不影响本轮）：{}", e.getMessage());
        }
    }
}
