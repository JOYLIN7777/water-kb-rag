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

    private final VectorStore vectorStore;
    private final VectorStoreAdminRepository adminRepository;
    private final RagProperties props;
    private final ObjectMapper objectMapper;

    public ChatRetrievalService(VectorStore vectorStore, VectorStoreAdminRepository adminRepository,
                                RagProperties props, ObjectMapper objectMapper) {
        this.vectorStore = vectorStore;
        this.adminRepository = adminRepository;
        this.props = props;
        this.objectMapper = objectMapper;
    }

    /**
     * 执行向量检索。
     */
    public List<Document> retrieve(String question) {
        try {
            List<Document> result = vectorStore.similaritySearch(SearchRequest.builder()
                    .query(question)
                    .topK(props.getTopK())
                    .similarityThreshold(props.getSimilarityThreshold())
                    .build());
            return result == null ? List.of() : result;
        } catch (Exception e) {
            log.error("向量检索失败，本次回答将不带知识库上下文", e);
            return List.of();
        }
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
