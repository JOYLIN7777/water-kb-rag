package com.joylin.waterkb.service;

import com.joylin.waterkb.common.exception.BizException;
import com.joylin.waterkb.mapper.OrgStore;
import com.joylin.waterkb.mapper.VectorStoreAdminRepository;
import com.joylin.waterkb.vo.DocActionVO;
import com.joylin.waterkb.vo.UploadResult;
import com.joylin.waterkb.vo.doc.DocVO.ChunkVO;
import com.joylin.waterkb.vo.doc.DocVO.ChunksVO;
import com.joylin.waterkb.vo.doc.DocVO.FormatsVO;
import com.joylin.waterkb.vo.doc.DocVO.ItemVO;
import org.springframework.boot.autoconfigure.web.servlet.MultipartProperties;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 文档管理业务服务。
 */
@Service
public class DocumentService {

    private final DocumentIngestService ingestService;
    private final VectorStoreAdminRepository adminRepository;
    private final MultipartProperties multipartProperties;
    private final OrgStore orgStore;

    public DocumentService(DocumentIngestService ingestService,
                           VectorStoreAdminRepository adminRepository,
                           MultipartProperties multipartProperties,
                           OrgStore orgStore) {
        this.ingestService = ingestService;
        this.adminRepository = adminRepository;
        this.multipartProperties = multipartProperties;
        this.orgStore = orgStore;
    }

    /**
     * 上传并入库文档。
     */
    public UploadResult upload(String fileName, byte[] bytes, boolean includeSubtree) throws IOException {
        Set<String> allowed = DocumentIngestService.getSupportedExtensions();
        if (fileName == null || !allowed.contains(extension(fileName))) {
            throw BizException.badRequest("不支持的文件格式，当前支持：" + String.join(" / ", allowed));
        }
        return ingestService.ingest(fileName, bytes, includeSubtree);
    }

    /**
     * 支持的文档格式。
     */
    public FormatsVO formats() {
        List<String> list = DocumentIngestService.getSupportedExtensions().stream().sorted().toList();
        return new FormatsVO(list, list.size(), multipartProperties.getMaxFileSize().toBytes());
    }

    /**
     * 文档清单。
     */
    public List<ItemVO> list() {
        List<ItemVO> out = new ArrayList<>();
        for (Map<String, Object> m : adminRepository.listDocuments()) {
            out.add(new ItemVO(str(m.get("fileName")), str(m.get("displayName")),
                    asInt(m.get("chunks")), str(m.get("uploadedAt")), str(m.get("ownerUser")),
                    str(m.get("tenantId")), (Boolean) m.get("visibleSubtree")));
        }
        return out;
    }

    /**
     * 文档分片清单。
     */
    public ChunksVO chunks(String fileName) {
        Map<String, Object> res = adminRepository.listChunks(fileName);
        List<ChunkVO> chunks = new ArrayList<>();
        if (res.get("chunks") instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m) {
                    chunks.add(new ChunkVO(asInt(m.get("chunkIndex")), str(m.get("content")),
                            str(m.get("uploadedAt"))));
                }
            }
        }
        return new ChunksVO(fileName, asInt(res.get("total")), (Boolean) res.get("truncated"), chunks);
    }

    /**
     * 删除文档。
     */
    public DocActionVO delete(String fileName, String tenantId) {
        int deleted = adminRepository.deleteByFileName(fileName, tenantId);
        if (deleted == 0) {
            String tenant = adminRepository.findDocTenant(fileName);
            if (tenant != null && !tenant.isBlank()) {
                throw BizException.forbidden("「" + fileName + "」归属其他部门（"
                        + orgName(tenant) + "），只能删除本部门的文档");
            }
            throw BizException.notFound("知识库中不存在文档：" + fileName);
        }
        return new DocActionVO(null, deleted, fileName);
    }

    private String orgName(String key) {
        return orgStore.nameMap().getOrDefault(key, key);
    }

    private static String str(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static Integer asInt(Object v) {
        return v instanceof Number n ? n.intValue() : null;
    }

    private String extension(String name) {
        int i = name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i + 1).toLowerCase(Locale.ROOT);
    }
}
