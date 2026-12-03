package com.joylin.waterkb.controller;

import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.security.RequirePermission;
import com.joylin.waterkb.service.DocumentService;
import com.joylin.waterkb.vo.DocActionVO;
import com.joylin.waterkb.vo.UploadResult;
import com.joylin.waterkb.vo.doc.DocVO.ChunksVO;
import com.joylin.waterkb.vo.doc.DocVO.FormatsVO;
import com.joylin.waterkb.vo.doc.DocVO.ItemVO;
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
import io.swagger.v3.oas.annotations.Operation;

/**
 * 文档上传接口。
 */
@RestController
@RequestMapping("/api/docs")
public class DocumentController {

    private final DocumentService docs;

    public DocumentController(DocumentService docs) {
        this.docs = docs;
    }

    /**
     * 上传文档。
     */
    @Operation(summary = "上传文档。")
    @PostMapping("/upload")
    @RequirePermission(Permission.DOC_WRITE)
    public UploadResult upload(@RequestParam("file") MultipartFile file,
                               @RequestParam(value = "includeSubtree", defaultValue = "false") boolean includeSubtree)
            throws IOException {
        return docs.upload(file.getOriginalFilename(), file.getBytes(), includeSubtree);
    }

    /**
     * 支持的文档格式。
     */
    @Operation(summary = "支持的文档格式。")
    @GetMapping(value = "/formats", produces = MediaType.APPLICATION_JSON_VALUE)
    public FormatsVO formats() {
        return docs.formats();
    }

    /**
     * 文档清单。
     */
    @Operation(summary = "文档清单。")
    @GetMapping(value = "/list", produces = MediaType.APPLICATION_JSON_VALUE)
    @RequirePermission(Permission.DOC_READ)
    public List<ItemVO> list() {
        return docs.list();
    }

    /**
     * 文档分片清单。
     */
    @Operation(summary = "文档分片清单。")
    @GetMapping(value = "/chunks", produces = MediaType.APPLICATION_JSON_VALUE)
    @RequirePermission(Permission.DOC_READ)
    public ChunksVO chunks(@RequestParam String fileName) {
        return docs.chunks(fileName);
    }

    /**
     * 删除文档。
     */
    @Operation(summary = "删除文档。")
    @DeleteMapping
    @RequirePermission(Permission.DOC_DELETE)
    public DocActionVO delete(@RequestParam String fileName,
                              @RequestParam(value = "tenantId", required = false) String tenantId) {
        return docs.delete(fileName, tenantId);
    }
}
