package com.joylin.waterkb.service;

import com.joylin.waterkb.common.exception.BizException;
import com.joylin.waterkb.config.RagProperties;
import com.joylin.waterkb.security.UserContext;
import com.joylin.waterkb.vo.UploadResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 文档入库服务：切分文本、写入元数据、批量向量化。
 */
@Service
public class DocumentIngestService {

    private static final Logger log = LoggerFactory.getLogger(DocumentIngestService.class);

    private final VectorStore vectorStore;
    private final ParagraphSplitter splitter;
    private final RagProperties props;
    private final DocumentTextExtractor extractor;
    private final OcrProcessor ocrProcessor;

    public DocumentIngestService(VectorStore vectorStore, ParagraphSplitter splitter, RagProperties props,
                                 DocumentTextExtractor extractor, OcrProcessor ocrProcessor) {
        this.vectorStore = vectorStore;
        this.splitter = splitter;
        this.props = props;
        this.extractor = extractor;
        this.ocrProcessor = ocrProcessor;
    }

    /**
     * 支持的文件格式。
     */
    public static Set<String> getSupportedExtensions() {
        return DocumentTextExtractor.getSupportedExtensions();
    }

    /**
     * 兼容旧调用：默认不下发子树。
     */
    public UploadResult ingest(String fileName, byte[] bytes) throws IOException {
        return ingest(fileName, bytes, false);
    }

    /**
     * 解析文档并写入向量库。
     *
     * @return 入库结果（文件名、切片数、字符数）
     */
    public UploadResult ingest(String fileName, byte[] bytes, boolean includeSubtree) throws IOException {
        String ext = extractor.extension(fileName);
        String text = extractor.extract(fileName, bytes);
        // 扫描版 PDF / 图片没有文本层，Tika 解析为空 → OCR 兜底
        if (text == null || text.isBlank()) {
            if ("pdf".equals(ext) || extractor.isImageExt(ext)) {
                text = ocrProcessor.ocr(fileName, bytes, ext);
            }
        }
        if (text == null || text.isBlank()) {
            throw BizException.badRequest("文件解析结果为空：不是可识别的扫描件，或文件内容本身为空");
        }

        List<String> chunks = splitter.split(text);
        List<Document> docs = new ArrayList<>(chunks.size());
        for (int i = 0; i < chunks.size(); i++) {
            Map<String, Object> meta = new HashMap<>();
            // 元数据随向量一起入库，检索时可回传给前端做引用溯源
            meta.put("fileName", fileName);
            meta.put("chunkIndex", i);
            meta.put("totalChunks", chunks.size());
            // 写入带 Z 的 UTC 绝对时间：ES 的 date 字段按 UTC 解释
            meta.put("uploadedAt", Instant.now().toString());
            UserContext.CurrentUser user = UserContext.get();
            meta.put("ownerUser", user.userId());
            // 部门知识库隔离：文档归属上传者部门，可见性见 EsHybridSearchService
            meta.put("tenantId", user.tenantId());
            meta.put("visibleSubtree", includeSubtree);
            List<String> groups = new ArrayList<>(user.groups());
            if (groups.isEmpty()) {
                groups.add("public");
            }
            meta.put("allowedGroups", groups);
            docs.add(new Document(chunks.get(i), meta));
        }

        // 分批向量化入库：embedding 接口限制单次请求条数，一次性提交会报 400
        int batchSize = Math.max(1, props.getEmbeddingBatchSize());
        int batchNo = 0;
        try {
            for (int start = 0; start < docs.size(); start += batchSize) {
                int end = Math.min(start + batchSize, docs.size());
                vectorStore.add(docs.subList(start, end));
                batchNo++;
            }
        } catch (Exception e) {
            // 记录已写入批次数：排障时能判断残缺到哪一批，不自动删旧切片
            log.error("文档入库失败：{}，已写入 {} 批后中断，请重新上传完整文档", fileName, batchNo, e);
            throw e;
        }
        log.info("文档入库完成：{}，共 {} 个切片（{} 批），{} 字符",
                fileName, chunks.size(), (chunks.size() + batchSize - 1) / batchSize, text.length());
        return new UploadResult(fileName, chunks.size(), text.length());
    }
}
