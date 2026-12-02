package com.joylin.waterkb.controller;

import com.joylin.waterkb.service.DocumentIngestService;
import com.joylin.waterkb.mapper.VectorStoreAdminRepository;
import com.joylin.waterkb.mapper.OrgStore;
import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.security.RequirePermission;
import com.joylin.waterkb.vo.UploadResult;
import org.springframework.boot.autoconfigure.web.servlet.MultipartProperties;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 文档上传接口。
 */
@RestController
@RequestMapping("/api/docs")
public class DocumentController {

    private final DocumentIngestService ingestService;
    private final VectorStoreAdminRepository adminRepository;
    private final MultipartProperties multipartProperties;
    private final OrgStore orgStore;

    public DocumentController(DocumentIngestService ingestService,
            VectorStoreAdminRepository adminRepository,
            MultipartProperties multipartProperties,
            OrgStore orgStore) {
        this.ingestService = ingestService;
        this.adminRepository = adminRepository;
        this.multipartProperties = multipartProperties;
        this.orgStore = orgStore;
    }

    /**
     * 上传文档：解析 → 切片 → 向量化入库。
     * 支持的格式与解析服务共用同一份定义（避免两处硬编码不一致）。
     */
    @PostMapping("/upload")
    @RequirePermission(Permission.DOC_WRITE)
    public UploadResult upload(@RequestParam("file") MultipartFile file,
            @RequestParam(value = "includeSubtree", defaultValue = "false") boolean includeSubtree) throws IOException {
        String name = file.getOriginalFilename();
        Set<String> allowed = DocumentIngestService.getSupportedExtensions();
        if (name == null || !allowed.contains(extension(name))) {
            throw new IllegalArgumentException("不支持的文件格式，当前支持：" + String.join(" / ", allowed));
        }
        return ingestService.ingest(name, file.getBytes(), includeSubtree);
    }

    /**
     * 查询支持的格式列表（前端上传区动态展示 + 文件大小前端预检）。
     */
    @GetMapping(value = "/formats", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> formats() {
        List<String> list = DocumentIngestService.getSupportedExtensions().stream().sorted().toList();
        return Map.of("extensions", list, "count", list.size(),
                "maxFileSizeBytes", multipartProperties.getMaxFileSize().toBytes());
    }

    /**
     * 知识库文档清单（按文件名聚合：切片数、最近上传时间）。
     */
    @GetMapping(value = "/list", produces = MediaType.APPLICATION_JSON_VALUE)
    @RequirePermission(Permission.DOC_READ)
    public List<Map<String, Object>> list() {
        return adminRepository.listDocuments();
    }

    /**
     * 单份文档的分片清单（后台"分片预览"树状展开用）。
     * 只返回切片序号与正文，不带向量；越权由 ES 侧的可见范围查询拦截。
     */
    @GetMapping(value = "/chunks", produces = MediaType.APPLICATION_JSON_VALUE)
    @RequirePermission(Permission.DOC_READ)
    public Map<String, Object> chunks(@RequestParam String fileName) {
        Map<String, Object> res = adminRepository.listChunks(fileName);
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("fileName", fileName);
        out.put("total", res.getOrDefault("total", 0));
        out.put("truncated", res.getOrDefault("truncated", false));
        out.put("chunks", res.getOrDefault("chunks", List.of()));
        return out;
    }

    /**
     * 删除单个知识文档（按文件名删除其全部切片）。
     * 非 admin 只能删本部门的：别的部门的同名文档即使可见（上级看下级/下发）也删不掉。
     */
    @DeleteMapping
    @RequirePermission(Permission.DOC_DELETE)
    public com.joylin.waterkb.vo.MessageVO delete(@RequestParam String fileName,
            @RequestParam(value = "tenantId", required = false) String tenantId) {
        int deleted = adminRepository.deleteByFileName(fileName, tenantId);
        if (deleted == 0) {
            String tenant = adminRepository.findDocTenant(fileName);
            if (tenant != null && !tenant.isBlank()) {
                throw new IllegalArgumentException("「" + fileName + "」归属其他部门（"
                        + orgName(tenant) + "），只能删除本部门的文档");
            }
            throw new IllegalArgumentException("知识库中不存在文档：" + fileName);
        }
        return new com.joylin.waterkb.vo.MessageVO(null, null, null, null, null, null, null, null, null, null, null, deleted, fileName, null, null, null, null, null, null, null, null, null);
    }

    /**

     * 部门键 → 名称（组织已删时回键本身）

     */
    private String orgName(String key) {
        String name = orgStore.nameMap().getOrDefault(key, key);
        return name.equals(key) ? key : name;
    }

    private String extension(String name) {
        int i = name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i + 1).toLowerCase(Locale.ROOT);
    }
}
