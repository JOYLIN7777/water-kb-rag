package com.joylin.waterkb.vo.doc;

import java.util.List;

/**
 * 知识文档出参。
 */
public final class DocVO {

    private DocVO() {
    }

    /**
     * 支持的上传格式。
     */
    public record FormatsVO(List<String> extensions, Integer count, Long maxFileSizeBytes) {
    }

    /**
     * 文档清单条目。
     */
    public record ItemVO(String fileName, String displayName, Integer chunks, String uploadedAt,
                         String ownerUser, String tenantId, Boolean visibleSubtree) {
    }

    /**
     * 文档分片。
     */
    public record ChunkVO(Integer chunkIndex, String content, String uploadedAt) {
    }

    /**
     * 文档分片清单。
     */
    public record ChunksVO(String fileName, Integer total, Boolean truncated, List<ChunkVO> chunks) {
    }
}
