package com.joylin.waterkb.service;

import com.joylin.waterkb.common.exception.BizException;
import com.fasterxml.jackson.databind.JsonNode;
import com.joylin.waterkb.config.EsProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.joylin.waterkb.security.UserContext;

/**
 * ES 混合检索服务（作品集核心）：BM25 全文 + kNN 向量 + RRF 融合 + 行级权限强制过滤。
 */
@Service
public class EsHybridSearchService {

    private static final Logger log = LoggerFactory.getLogger(EsHybridSearchService.class);

    private final EsIndexService es;
    private final EsProperties props;
    private final EmbeddingModel embeddingModel;
    private final DocVisibilityService visibility;

    public EsHybridSearchService(EsIndexService es, EsProperties props, EmbeddingModel embeddingModel,
            DocVisibilityService visibility) {
        this.es = es;
        this.props = props;
        this.embeddingModel = embeddingModel;
        this.visibility = visibility;
    }

    /**
     * 检索模式：用于 A/B 对比演示
     */
    public enum Mode { BM25, KNN, HYBRID }

    /**
     * 混合检索（默认 HYBRID）。权限过滤强制注入，调用方无法关闭。
     */
    public List<Document> search(String question) {
        return search(question, Mode.HYBRID);
    }

    public List<Document> search(String question, Mode mode) {
        return search(question, mode, props.getTopK());
    }

    /**
     * 指定返回条数的检索。
     * 上层（RAG 问答）会按自己的召回规模传 topK，不能一律用 EsProperties 的默认值，
     * 否则「文档被切成十几片、问题要跨多片回答」的场景永远只能拿到寥寥几条。
     */
    public List<Document> search(String question, int topK) {
        return search(question, Mode.HYBRID, topK);
    }

    public List<Document> search(String question, Mode mode, int topK) {
        try {
            String filter = buildPermissionFilter();
            // RRF 的候选窗口要比最终 Top-K 大，否则融合后可选范围不足
            int limit = topK > 0 ? topK : props.getTopK();
            int window = Math.max(limit * 4, 20);
            switch (mode) {
                case BM25 -> {
                    return parseHits(es.search(props.getIndex(), buildBm25Dsl(question, filter, window)));
                }
                case KNN -> {
                    float[] vector = embeddingModel.embed(question);
                    return parseHits(es.search(props.getIndex(), buildKnnDsl(vector, filter, window)));
                }
                case HYBRID -> {
                    float[] vector = embeddingModel.embed(question);
                    List<Document> bm25 = parseHits(es.search(props.getIndex(), buildBm25Dsl(question, filter, window)));
                    List<Document> knn = parseHits(es.search(props.getIndex(), buildKnnDsl(vector, filter, window)));
                    return rrfFuse(bm25, knn, limit);
                }
                default -> throw BizException.badRequest("未知检索模式：" + mode);
            }
        } catch (Exception e) {
            log.error("ES 混合检索失败，降级为空：{}", e.getMessage());
            return List.of();
        }
    }

    /**
     * 兼容旧调用/单测的统一入口：HYBRID 模式返回其中一路 DSL（融合逻辑在 Java 侧）
     */
    String buildDsl(String question, float[] vector, Mode mode) {
        String filter = buildPermissionFilter();
        int window = Math.max(props.getTopK() * 4, 20);
        if (mode == Mode.KNN) {
            return buildKnnDsl(vector, filter, window);
        }
        return buildBm25Dsl(question, filter, window);
    }

    /** 纯全文 DSL：match + 权限 filter。standard analyzer 对中文按字切分，
     *  单字召回宽但精度低——这正是要用向量检索弥补的地方。 */
    String buildBm25Dsl(String question, String filter, int window) {
        return "{\"size\":" + window + ",\"query\":{\"bool\":{\"must\":[{\"match\":{\"content\":"
                + jsonString(question) + "}}],\"filter\":[" + filter + "]}}}";
    }

    /**
     * 纯向量 DSL：ES 8.13 的 knn 是顶层字段，不能塞进 query。
     */
    String buildKnnDsl(float[] vector, String filter, int window) {
        // ES 要求 num_candidates >= k，否则整个请求 400。
        // 上层传大 topK 时窗口会被放大到几百，这里必须跟着抬，不能用固定默认值。
        int candidates = Math.max(props.getKnnCandidates(), window);
        return "{\"size\":" + window + ",\"knn\":{\"field\":\"embedding\",\"query_vector\":["
                + joinVector(vector) + "],\"k\":" + window + ",\"num_candidates\":"
                + candidates + ",\"filter\":[" + filter + "]}}";
    }

    /**
     * 应用层 RRF 融合：按 esId 去重，score=Σ1/(k+rank)，rank 从 1 开始，取 Top-K。
     * 与 ES 8.15 retriever 的 rrf 算法一致，但跨版本可用且结果可解释。
     */
    List<Document> rrfFuse(List<Document> bm25, List<Document> knn) {
        return rrfFuse(bm25, knn, props.getTopK());
    }

    List<Document> rrfFuse(List<Document> bm25, List<Document> knn, int limit) {
        int k = props.getRrfRankConstant();
        Map<String, Fused> fused = new LinkedHashMap<>();
        accumulate(fused, bm25, k);
        accumulate(fused, knn, k);
        return fused.values().stream()
                .sorted(Comparator.comparingDouble(Fused::score).reversed())
                .limit(limit > 0 ? limit : props.getTopK())
                .map(f -> {
                    Document d = f.doc();
                    // 展示给前端的 score 必须是 RRF 融合分，否则实验页会把 BM25 原始分
                    // 误标成 RRF 结果；原始分保留在 rawScore 供排障
                    d.getMetadata().put("rawScore", d.getMetadata().get("score"));
                    d.getMetadata().put("score", f.score());
                    return d;
                })
                .toList();
    }

    private void accumulate(Map<String, Fused> fused, List<Document> docs, int k) {
        for (int i = 0; i < docs.size(); i++) {
            Document d = docs.get(i);
            String id = String.valueOf(d.getMetadata().getOrDefault("esId", d.getText()));
            double gain = 1.0 / (k + i + 1);
            fused.compute(id, (key, old) -> old == null ? new Fused(d, gain) : old.add(gain));
        }
    }

    private record Fused(Document doc, double score) {
        Fused add(double gain) {
            return new Fused(doc, score + gain);
        }
    }

    /**
     * 行级权限过滤条件：委托 {@link DocVisibilityService}（部门层级可见模型）。
     * 保留方法是为了单测与旧调用——规则本身只在 DocVisibilityService 一处维护。
     */
    String buildPermissionFilter() {
        return visibility.visibilityFilter();
    }

    /**
     * 解析 ES hits → Spring AI Document（保留 esId 供 RRF 去重、fileName/chunkIndex 供引用溯源）
     */
    private List<Document> parseHits(JsonNode root) {
        List<Document> out = new ArrayList<>();
        JsonNode hits = root.path("hits").path("hits");
        Iterator<JsonNode> it = hits.elements();
        while (it.hasNext()) {
            JsonNode hit = it.next();
            JsonNode src = hit.path("_source");
            String text = src.path("content").asText("");
            if (text.isEmpty()) {
                continue;
            }
            Map<String, Object> meta = new HashMap<>();
            meta.put("esId", hit.path("_id").asText(""));
            meta.put("fileName", src.path("fileName").asText("未知文件"));
            meta.put("chunkIndex", src.path("chunkIndex").asInt(0));
            meta.put("score", hit.path("_score").asDouble(0));
            out.add(new Document(text, meta));
        }
        return out;
    }

    private static String joinVector(float[] vector) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(vector[i]);
        }
        return sb.toString();
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON_MAPPER =
            new com.fasterxml.jackson.databind.ObjectMapper();

    private static String jsonString(String s) {
        // 手写转义漏了 tab/退格/翻页及 0x00-0x1F 控制字符：用户问题含这些字符时
        // 生成非法 ES DSL → 400 → 检索静默返回空，被误判为"知识库无资料"。
        try {
            return JSON_MAPPER.writeValueAsString(s == null ? "" : s);
        } catch (Exception e) {
            return "\"\"";  // 理论上不会发生
        }
    }
}
