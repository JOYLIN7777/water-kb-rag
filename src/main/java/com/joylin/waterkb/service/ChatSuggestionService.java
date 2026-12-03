package com.joylin.waterkb.service;

import com.joylin.waterkb.mapper.ModelConfigRepository;
import com.joylin.waterkb.model.ModelConfig;
import com.joylin.waterkb.security.UserContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 推荐问题与追问服务。
 */
@Service
public class ChatSuggestionService {

    private static final Logger log = LoggerFactory.getLogger(ChatSuggestionService.class);

    private static final long POOL_TTL_MS = 30 * 60 * 1000;
    private static final long POOL_CLEANUP_INTERVAL_MS = 5 * 60 * 1000;

    private static final String FOLLOWUP_BEGIN = "【推荐追问】";
    private static final String FOLLOWUP_END = "【推荐追问结束】";

    private final ConcurrentHashMap<String, SuggestionPool> suggestionPools = new ConcurrentHashMap<>();
    private volatile long lastPoolCleanup;

    private final ChatRetrievalService retrieval;
    private final ModelConfigRepository modelConfigRepository;
    private final ModelRegistry modelRegistry;
    private final LlmCircuitBreaker breaker;

    public ChatSuggestionService(ChatRetrievalService retrieval,
                                 ModelConfigRepository modelConfigRepository,
                                 ModelRegistry modelRegistry,
                                 LlmCircuitBreaker breaker) {
        this.retrieval = retrieval;
        this.modelConfigRepository = modelConfigRepository;
        this.modelRegistry = modelRegistry;
        this.breaker = breaker;
    }

    /**
     * 首页推荐问题。
     */
    public List<String> suggestQuestions(String[] seeds, int count) {
        return suggestQuestions(seeds, count, false);
    }

    /**
     * 首页推荐问题，支持换一批。
     */
    public List<String> suggestQuestions(String[] seeds, int count, boolean refresh) {
        long now = System.currentTimeMillis();
        cleanSuggestionPools(now);
        String poolKey = suggestionKey();
        SuggestionPool pool = suggestionPools.get(poolKey);
        if (pool != null && now - pool.createdAt < POOL_TTL_MS && !pool.batches.isEmpty()) {
            return refresh ? pool.next() : pool.batches.get(0);
        }
        try {
            StringBuilder context = new StringBuilder();
            context.append("知识库文档主题（仅列出能检索到真实内容的文档）：\n");
            int listed = 0;
            for (Map<String, Object> d : retrieval.visibleDocuments()) {
                String name = String.valueOf(d.getOrDefault("fileName", "")).trim();
                if (name.isEmpty() || "null".equals(name)) {
                    continue;
                }
                List<Document> probe = retrieval.sampleChunks(name, 1);
                if (probe.isEmpty()) {
                    continue;
                }
                String probeName = String.valueOf(probe.get(0).getMetadata() == null ? ""
                        : probe.get(0).getMetadata().getOrDefault("fileName", ""));
                if (!probeName.isBlank() && !probeName.equals(name)) {
                    continue;
                }
                context.append("- ").append(name.replaceAll("\\.[^.]+$", "")).append("\n");
                String text = String.valueOf(probe.get(0).getText() == null ? "" : probe.get(0).getText())
                        .replaceAll("\\s+", " ").trim();
                if (!text.isEmpty()) {
                    context.append("  内容：").append(text.length() > 120 ? text.substring(0, 120) : text).append("\n");
                }
                if (++listed >= 12 || context.length() > 2000) {
                    break;
                }
            }
            for (int i = 0; i < Math.min(3, seeds.length); i++) {
                for (Document d : retrieval.sampleChunks(seeds[i], 1)) {
                    String text = String.valueOf(d.getText() == null ? "" : d.getText()).replaceAll("\\s+", " ").trim();
                    if (text.isEmpty()) {
                        continue;
                    }
                    context.append("片段：").append(text.length() > 160 ? text.substring(0, 160) : text).append("\n");
                }
            }
            if (listed == 0 || context.length() < 40) {
                return List.of();
            }

            ModelConfig config = modelConfigRepository.findAll().stream()
                    .filter(m -> "CHAT".equalsIgnoreCase(m.getType()) && m.isEnabled()
                            && m.getBaseUrl() != null && m.getBaseUrl().contains("dashscope"))
                    .findFirst().orElse(modelConfigRepository.findActive("CHAT"));
            if (config == null) {
                return List.of();
            }
            ChatClient client = modelRegistry.chatClientFor(config);
            int generateCount = Math.max(8, count * 4);
            String prompt = "你是水利知识库的引导助手。下面是知识库真实文档的主题和片段。\n"
                    + "请提出 " + generateCount + " 个用户最可能关心的、面向文档整体内容的问题，帮助用户了解这个知识库能回答什么。\n"
                    + "严格要求：\n"
                    + "1. 只能针对上面「列出了内容」的文档提问题，禁止提及没有给出内容的文档名；不要引用片段里的具体数字、行号、小节号或半截句子；\n"
                    + "2. 覆盖不同主题，问法多样（是什么/有哪些要求/怎么操作/什么条件下/为什么）；\n"
                    + "3. 每个问题 10-30 个字，通顺完整，以中文问号结尾；\n"
                    + "4. 只输出问题本身，每行一个，不要编号、不要解释。\n\n"
                    + context;
            if (!breaker.allowCall()) {
                return List.of();
            }
            String raw;
            try {
                raw = client.prompt().system("你是问题生成助手，只输出问题列表。").user(prompt).call().content();
                breaker.recordSuccess();
            } catch (Exception e) {
                breaker.recordFailure();
                log.warn("推荐问题生成失败，本轮走规则兜底：{}", e.getMessage());
                return List.of();
            }
            List<String> out = new ArrayList<>();
            if (raw != null) {
                for (String line : raw.split("\\r?\\n")) {
                    String q = line.replaceAll("^\\s*\\d+[.、)]\\s*", "").replaceAll("^[-*•]\\s*", "")
                            .replaceAll("[?？\\s]+$", "").trim();
                    if (q.length() >= 8 && q.length() <= 40 && !out.contains(q + "？")) {
                        out.add(q + "？");
                    }
                    if (out.size() >= generateCount) {
                        break;
                    }
                }
            }
            if (out.isEmpty()) {
                return List.of();
            }
            List<List<String>> batches = new ArrayList<>();
            for (int i = 0; i < out.size(); i += count) {
                batches.add(List.copyOf(out.subList(i, Math.min(i + count, out.size()))));
            }
            SuggestionPool fresh = new SuggestionPool(batches);
            suggestionPools.put(poolKey, fresh);
            fresh.cursor.incrementAndGet();
            return batches.get(0);
        } catch (Exception e) {
            log.warn("模型整理推荐问题失败，回退规则生成：{}", e.getMessage());
            return List.of();
        }
    }

    /**
     * 兜底追问。
     */
    public List<String> fallbackFollowUps(String question, List<Document> hits) {
        List<String> out = new ArrayList<>();
        if (hits != null) {
            LinkedHashSet<String> docs = new LinkedHashSet<>();
            for (Document d : hits) {
                Object name = d.getMetadata() == null ? null : d.getMetadata().get("fileName");
                if (name != null && !String.valueOf(name).isBlank()) {
                    String n = String.valueOf(name).replaceAll("\\.[^.]+$", "");
                    if (n.length() <= 30) {
                        docs.add(n);
                    }
                }
                if (docs.size() >= 2) {
                    break;
                }
            }
            int i = 0;
            for (String doc : docs) {
                out.add("「" + doc + "」中有哪些关键要求？");
                if (++i >= 2) {
                    break;
                }
            }
        }
        if (out.isEmpty() && question != null && !question.isBlank()) {
            out.add("如何上传相关资料到知识库？");
            out.add("如何确认我对知识库的访问权限？");
        }
        return out;
    }

    /**
     * 从回答中剥离推荐追问标记块。
     */
    public FollowUps extractFollowUps(String answer) {
        if (answer == null || !answer.contains(FOLLOWUP_BEGIN)) {
            return new FollowUps(answer == null ? "" : answer, List.of());
        }
        int begin = answer.lastIndexOf(FOLLOWUP_BEGIN);
        int end = answer.indexOf(FOLLOWUP_END, begin + FOLLOWUP_BEGIN.length());
        if (end < 0) {
            return new FollowUps(answer, List.of());
        }
        String body = (answer.substring(0, begin) + answer.substring(end + FOLLOWUP_END.length())).trim();
        String block = answer.substring(begin + FOLLOWUP_BEGIN.length(), end);
        List<String> questions = new ArrayList<>();
        for (String line : block.split("\\R")) {
            String q = stripBullet(line.trim());
            if (q.isEmpty()) {
                continue;
            }
            if (!q.endsWith("？") && !q.endsWith("?")) {
                q = q + "？";
            }
            if (q.length() <= 60) {
                questions.add(q);
            }
            if (questions.size() >= 3) {
                break;
            }
        }
        return new FollowUps(body, questions);
    }

    /**
     * 清理过期推荐池。
     */
    private void cleanSuggestionPools(long now) {
        if (now - lastPoolCleanup < POOL_CLEANUP_INTERVAL_MS) {
            return;
        }
        lastPoolCleanup = now;
        suggestionPools.entrySet().removeIf(e -> now - e.getValue().createdAt > POOL_TTL_MS);
    }

    /**
     * 推荐池键。
     */
    private String suggestionKey() {
        UserContext.CurrentUser user = UserContext.get();
        if (user == null) {
            return "anonymous";
        }
        return (user.tenantId() == null ? "default" : user.tenantId()) + "::"
                + (user.userId() == null ? "anonymous" : user.userId());
    }

    private String stripBullet(String line) {
        return line.replaceFirst("^[-–—•*·\\d一二三四五六七八九十、.\\s]+", "").trim();
    }

    /**
     * 回答正文与推荐追问。
     */
    public record FollowUps(String body, List<String> questions) {
    }

    /**
     * 推荐问题批次池。
     */
    private static class SuggestionPool {
        final long createdAt;
        final List<List<String>> batches;
        final AtomicInteger cursor;

        SuggestionPool(List<List<String>> batches) {
            this.createdAt = System.currentTimeMillis();
            this.batches = batches;
            this.cursor = new AtomicInteger(0);
        }

        List<String> next() {
            if (batches.isEmpty()) {
                return List.of();
            }
            int i = Math.abs(cursor.getAndIncrement() % batches.size());
            return batches.get(i);
        }
    }
}
