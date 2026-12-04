package com.joylin.waterkb.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.joylin.waterkb.config.RagProperties;
import com.joylin.waterkb.mapper.DocumentSummaryRow;
import com.joylin.waterkb.mapper.VectorStoreAdminRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 检索与上下文文本服务。
 */
@Service
public class ChatRetrievalService {

    private static final Logger log = LoggerFactory.getLogger(ChatRetrievalService.class);

    /**
     * 相对分数下限：低于首条该比例的片段视为弱相关，不进入上下文与引用。
     */
    private static final double RELATIVE_SCORE_FLOOR = 0.6;

    private final VectorStore vectorStore;
    private final VectorStoreAdminRepository adminRepository;
    private final RagProperties props;
    private final ObjectMapper objectMapper;
    private final RagRerankService rerankService;

    public ChatRetrievalService(VectorStore vectorStore, VectorStoreAdminRepository adminRepository,
                                RagProperties props, ObjectMapper objectMapper,
                                RagRerankService rerankService) {
        this.vectorStore = vectorStore;
        this.adminRepository = adminRepository;
        this.props = props;
        this.objectMapper = objectMapper;
        this.rerankService = rerankService;
    }

    /**
     * 执行向量检索。
     */
    public List<Document> retrieve(String question) {
        return retrieve(question, question);
    }

    /**
     * 召回 + 语义重排。
     *
     * @param retrievalQuery 用于召回（追问时带上一轮主题词，提高召回命中率）
     * @param rerankQuery    用于判分（追问时应是补全后的完整意图，语义更完整）
     */
    public List<Document> retrieve(String retrievalQuery, String rerankQuery) {
        return retrieve(retrievalQuery, rerankQuery, false);
    }

    /**
     * @param wideRecall 列举型问题传 true，重排时放宽阈值并多留片段
     */
    public List<Document> retrieve(String retrievalQuery, String rerankQuery, boolean wideRecall) {
        try {
            // 多召回一些候选，交给重排裁剪：召回只负责「不漏」，重排负责「不错」
            List<Document> result = vectorStore.similaritySearch(SearchRequest.builder()
                    .query(retrievalQuery)
                    .topK(Math.max(props.getTopK() * 4, 20))
                    .similarityThreshold(props.getSimilarityThreshold())
                    .build());
            List<Document> recalled = result == null ? List.of() : result;
            if (rerankService.enabled()) {
                return rerankService.rerank(rerankQuery == null ? retrievalQuery : rerankQuery, recalled, wideRecall);
            }
            return trimWeakHits(recalled);
        } catch (Exception e) {
            log.error("向量检索失败，本次回答将不带知识库上下文", e);
            return List.of();
        }
    }

    /**
     * 只保留与首条分数接近的片段。
     * 检索一定返回 topK 条，哪怕后面几条只是字面蹭到了关键词；
     * 这些弱相关片段会同时污染 prompt 和前端「引用来源」，必须按相对分数砍掉。
     */
    private static List<Document> trimWeakHits(List<Document> hits) {
        if (hits.size() <= 1) {
            return hits;
        }
        double top = scoreOf(hits.get(0));
        if (top <= 0) {
            return hits;
        }
        double floor = top * RELATIVE_SCORE_FLOOR;
        List<Document> out = new ArrayList<>();
        for (Document d : hits) {
            if (scoreOf(d) >= floor) {
                out.add(d);
            }
        }
        return out.isEmpty() ? hits : out;
    }

    /**
     * 取片段的相关性得分（不同检索模式量纲不同，只用相对值比较）。
     */
    private static double scoreOf(Document d) {
        Object s = d.getMetadata() == null ? null : d.getMetadata().get("score");
        return s instanceof Number n ? n.doubleValue() : 0;
    }

    /**
     * 按任意查询取真实片段。
     */
    public List<Document> sampleChunks(String query, int topK) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        try {
            List<Document> result = vectorStore.similaritySearch(SearchRequest.builder()
                    .query(query).topK(topK).similarityThreshold(0.0).build());
            return result == null ? List.of() : result;
        } catch (Exception e) {
            log.warn("推荐问题取片段失败：{}", e.getMessage());
            return List.of();
        }
    }

    /**
     * 当前账号可见的知识库文档。
     */
    public List<DocumentSummaryRow> visibleDocuments() {
        List<DocumentSummaryRow> docs = adminRepository.listDocuments();
        return docs == null ? List.of() : docs;
    }

    /**
     * 是否在问文档清单类元问题。
     */
    public boolean isDocumentListQuestion(String question) {
        String q = String.valueOf(question == null ? "" : question).replaceAll("\\s", "");
        return q.matches(".*(哪些文档|什么文档|文档有哪些|文档清单|可检索.{0,6}文档|能检索.{0,6}文档|知识库.{0,6}文档).*");
    }

    /**
     * 生成可见文档清单上下文。
     */
    public String documentListContext() {
        try {
            List<DocumentSummaryRow> docs = adminRepository.listDocuments();
            List<String> names = new ArrayList<>();
            if (docs != null) {
                for (DocumentSummaryRow d : docs) {
                    String name = String.valueOf(d.getFileName());
                    if (!name.isEmpty() && !"null".equals(name)) {
                        names.add(name);
                    }
                }
            }
            if (names.isEmpty()) {
                return "【知识库文档清单】当前没有可见文档。";
            }
            StringBuilder sb = new StringBuilder("【与本次问题相关的知识库文档（共 ")
                    .append(names.size()).append(" 份，按文件名列出）】\n");
            for (int i = 0; i < names.size(); i++) {
                sb.append(i + 1).append(". ").append(names.get(i)).append('\n');
            }
            return sb.toString();
        } catch (Exception e) {
            log.warn("文档清单上下文生成失败：{}", e.getMessage());
            return "（知识库文档清单暂时无法获取）";
        }
    }

    /**
     * 把检索片段拼成提示词上下文。
     */
    public String formatContext(List<Document> hits) {
        StringBuilder sb = new StringBuilder();
        int i = 1;
        for (Document d : hits) {
            Map<String, Object> meta = d.getMetadata();
            sb.append("【片段").append(i++).append("｜来源：")
                    .append(meta.getOrDefault("fileName", "未知文件")).append("】\n")
                    .append(d.getText()).append("\n\n");
        }
        // 明确告诉模型可用序号范围：否则它偶尔会凭空写出 [86] 这类不存在的编号。
        // 这里刻意用圆括号而不是【】：模型会模仿上下文里的括号风格，
        // 用【】时它曾在正文里写出空的「【】【】」，变成两个无指向的空引用标记。
        int total = i - 1;
        if (total > 0) {
            sb.append("（以上共 ").append(total).append(" 个片段，可用序号 1-").append(total)
                    .append("；引用时不得超出该范围）");
        }
        return sb.toString();
    }

    /**
     * 引用片段转为来源列表。
     */
    public List<Map<String, Object>> toSourceMaps(List<Document> hits) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : hits) {
            out.add(Map.of(
                    "fileName", String.valueOf(d.getMetadata().getOrDefault("fileName", "")),
                    "chunkIndex", String.valueOf(d.getMetadata().getOrDefault("chunkIndex", "")),
                    "preview", preview(d.getText(), 80)));
        }
        return out;
    }

    /**
     * 引用片段序列化为 JSON。
     */
    public String toSourcesJson(List<Document> hits) {
        try {
            return objectMapper.writeValueAsString(toSourceMaps(hits));
        } catch (Exception e) {
            log.warn("来源序列化失败：{}", e.getMessage());
            return "[]";
        }
    }

    /**
     * 截断文本用于预览。
     */
    public String preview(String text, int max) {
        String t = String.valueOf(text == null ? "" : text).replace("\n", " ").trim();
        return t.length() > max ? t.substring(0, max) + "…" : t;
    }
}
