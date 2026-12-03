package com.joylin.waterkb.vo.chat;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Set;

/**
 * 问答出参。
 */
public final class ChatVO {

    private ChatVO() {
    }

    /**
     * 会话附件。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AttachmentVO(Long id, String fileName, String mimeType, String content,
                               String question, Object createdAt) {
    }

    /**
     * 附件保存结果。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AttachmentSaveVO(List<Long> ids, Integer count) {
    }

    /**
     * 可选对话模型。
     */
    public record ModelVO(Long id, String name, String model, Boolean active, Boolean isDefault,
                          Integer contextWindow, String contextWindows) {
    }

    /**
     * 会话清单条目。
     */
    public record SessionItemVO(String id, String title, Long createdAt, Long updatedAt) {
    }

    /**
     * 引用片段。
     */
    public record SourceVO(String fileName, String chunkIndex, String preview) {
    }

    /**
     * 上下文用量构成。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ContextBreakdownVO(Long system, Long history, Long retrieval, Long question, Long tools) {
    }

    /**
     * 单轮用量。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record UsageVO(Integer promptTokens, Integer completionTokens, Integer totalTokens,
                          String model, Long durationMs, ContextBreakdownVO contextBreakdown, Boolean usedTool) {
    }

    /**
     * 历史消息。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record HistoryMessageVO(String role, String content, String ts, String id, String parentId,
                                   List<SourceVO> sources, UsageVO usage) {
    }

    /**
     * 工具权限条目。
     */
    public record ToolVO(String tool, String description, Boolean allowed,
                         Set<String> allowUsers, Set<String> allowGroups) {
    }
}
