package com.joylin.waterkb.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.joylin.waterkb.config.RagProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 语义重排：把召回的候选片段交给 rerank 模型逐条打分，
 * 只保留真正与当前问题相关的片段。
 *
 * 召回（BM25/向量/RRF）保证「可能相关的都进来」，但不保证「进来的都相关」；
 * 这里用交叉编码器对 (query, chunk) 联合打分，才是语义级判断。
 */
@Service
public class RagRerankService {

    private static final Logger log = LoggerFactory.getLogger(RagRerankService.class);

    /**
     * 相对分数下限：低于首条该比例的片段视为陪跑项。
     */
    private static final double RELATIVE_FLOOR = 0.35;

    private final ObjectMapper objectMapper;
    private final RagProperties props;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    /**
     * 是否启用重排；关闭时直接沿用召回顺序。
     */
    private final boolean enabled;
    private final String url;
    private final String model;
    private final String apiKey;
    /**
     * 相关性得分下限：低于此值的片段不进入上下文，也不展示为引用来源。
     */
    private final double threshold;

    public RagRerankService(ObjectMapper objectMapper, RagProperties props,
                            @Value("${rag.rerank.enabled:true}") boolean enabled,
                            @Value("${rag.rerank.url:https://dashscope.aliyuncs.com/api/v1/services/rerank/text-rerank/text-rerank}") String url,
                            @Value("${rag.rerank.model:gte-rerank-v2}") String model,
                            @Value("${rag.rerank.threshold:0.3}") double threshold,
                            @Value("${spring.ai.openai.api-key:}") String apiKey) {
        this.objectMapper = objectMapper;
        this.props = props;
        this.enabled = enabled;
        this.url = url;
        this.model = model;
        this.threshold = threshold;
        this.apiKey = apiKey;
    }

    /**
     * 是否启用语义重排。
     */
    public boolean enabled() {
        return enabled;
    }

    /**
     * 对召回结果重排并按相关性裁剪。
     *
     * @param query 用于判分的语义查询（追问时应是补全后的完整意图）
     * @param hits  召回片段
     * @return 相关片段，按得分降序；任何异常都退回原顺序，不影响主流程
     */
    public List<Document> rerank(String query, List<Document> hits) {
        return rerank(query, hits, false);
    }

    /**
     * @param wideRecall 列举型问题传 true：放宽阈值并多留片段，
     *                   否则「只讲一个接口的片段」会被判为回答不全而全部丢弃
     */
    public List<Document> rerank(String query, List<Document> hits, boolean wideRecall) {
        if (!enabled || hits == null || hits.size() <= 1 || apiKey == null || apiKey.isBlank()) {
            return hits == null ? List.of() : hits;
        }
        try {
            String body = buildBody(query, hits);
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .timeout(Duration.ofSeconds(10))
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = http.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                log.warn("重排接口返回 {}，沿用召回顺序：{}", response.statusCode(), abbreviate(response.body()));
                return hits;
            }
            return applyScores(response.body(), hits, wideRecall);
        } catch (Exception e) {
            log.warn("重排失败，沿用召回顺序：{}", e.getMessage());
            return hits;
        }
    }

    /**
     * 构造 rerank 请求体。
     */
    private String buildBody(String query, List<Document> hits) throws Exception {
        List<String> documents = new ArrayList<>();
        for (Document d : hits) {
            // 片段过长会拖慢打分且稀释语义，取前 800 字足够判断相关性
            String text = d.getText() == null ? "" : d.getText();
            documents.add(text.length() > 800 ? text.substring(0, 800) : text);
        }
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("query", query);
        input.put("documents", documents);
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("return_documents", false);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("input", input);
        payload.put("parameters", parameters);
        return objectMapper.writeValueAsString(payload);
    }

    /**
     * 解析打分结果并裁剪。
     */
    private List<Document> applyScores(String body, List<Document> hits, boolean wideRecall) throws Exception {
        JsonNode results = objectMapper.readTree(body).path("output").path("results");
        if (!results.isArray() || results.isEmpty()) {
            log.warn("重排结果为空，沿用召回顺序");
            return hits;
        }
        List<Map.Entry<Document, Double>> scored = new ArrayList<>();
        for (JsonNode node : results) {
            int index = node.path("index").asInt(-1);
            double score = node.path("relevance_score").asDouble(0);
            if (index >= 0 && index < hits.size()) {
                Document doc = hits.get(index);
                if (doc.getMetadata() != null) {
                    doc.getMetadata().put("rerankScore", score);
                }
                scored.add(Map.entry(doc, score));
            }
        }
        scored.sort(Comparator.comparingDouble((Map.Entry<Document, Double> e) -> e.getValue()).reversed());
        // 双阈值：绝对阈值挡整体无关，相对阈值挡「沾边的陪跑项」
        // （同一问题下，只出现通用词的文档常拿到首条一半左右的分数，靠相对线才能挡掉）
        double topScore = scored.get(0).getValue();
        double floor = wideRecall ? Math.min(threshold, 0.02) : Math.max(threshold, topScore * RELATIVE_FLOOR);
        List<Document> out = new ArrayList<>();
        for (Map.Entry<Document, Double> entry : scored) {
            if (entry.getValue() < floor) {
                continue;
            }
            // MMR 式去重：与已选片段高度重叠的跳过，避免同一段落切出来的几片占满上下文
            Document candidate = entry.getKey();
            if (out.stream().anyMatch(kept -> overlap(kept.getText(), candidate.getText()) > 0.7)) {
                continue;
            }
            out.add(candidate);
            if (out.size() >= (wideRecall ? Math.max(props.getTopK(), 15) : props.getTopK())) {
                break;
            }
        }
        if (out.isEmpty() && !scored.isEmpty()) {
            // 全部低于阈值时保留最高分的一条：完全不给上下文会直接触发拒答，
            // 而「有片段但可能不够全」至少在回答里能把话说清楚，再由引用归因决定展示哪些
            out.add(scored.get(0).getKey());
            log.info("重排后无片段达到阈值 {}，保留最高分片段兜底", threshold);
        }
        return out;
    }

    /**
     * 两段文本的重叠率（按 6 字窗口的 Jaccard 近似）。
     */
    private static double overlap(String a, String b) {
        if (a == null || b == null || a.isBlank() || b.isBlank()) {
            return 0;
        }
        java.util.Set<String> sa = grams(a);
        java.util.Set<String> sb = grams(b);
        if (sa.isEmpty() || sb.isEmpty()) {
            return 0;
        }
        java.util.Set<String> inter = new java.util.HashSet<>(sa);
        inter.retainAll(sb);
        java.util.Set<String> union = new java.util.HashSet<>(sa);
        union.addAll(sb);
        return (double) inter.size() / union.size();
    }

    /**
     * 文本的 6 字窗口集合。
     */
    private static java.util.Set<String> grams(String text) {
        String t = text.replaceAll("\\s+", "");
        java.util.Set<String> out = new java.util.HashSet<>();
        for (int i = 0; i + 6 <= t.length(); i += 3) {
            out.add(t.substring(i, i + 6));
        }
        return out;
    }

    private static String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() > 200 ? text.substring(0, 200) : text;
    }
}
