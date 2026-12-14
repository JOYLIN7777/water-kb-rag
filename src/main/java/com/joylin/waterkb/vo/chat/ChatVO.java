package com.joylin.waterkb.vo.chat;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * 问答出参。
 */
public final class ChatVO {

    private ChatVO() {
    }

    /**
     * 会话附件，由 MyBatis 直接映射。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class AttachmentVO {

        private Long id;
        private String fileName;
        private String mimeType;
        private String content;
        private String question;
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
        private LocalDateTime createdAt;

        public AttachmentVO() {
        }

        public AttachmentVO(Long id, String fileName, String mimeType, String content,
                            String question, LocalDateTime createdAt) {
            this.id = id;
            this.fileName = fileName;
            this.mimeType = mimeType;
            this.content = content;
            this.question = question;
            this.createdAt = createdAt;
        }

        public Long getId() {
            return id;
        }

        public void setId(Long id) {
            this.id = id;
        }

        public String getFileName() {
            return fileName;
        }

        public void setFileName(String fileName) {
            this.fileName = fileName;
        }

        public String getMimeType() {
            return mimeType;
        }

        public void setMimeType(String mimeType) {
            this.mimeType = mimeType;
        }

        public String getContent() {
            return content;
        }

        public void setContent(String content) {
            this.content = content;
        }

        public String getQuestion() {
            return question;
        }

        public void setQuestion(String question) {
            this.question = question;
        }

        public LocalDateTime getCreatedAt() {
            return createdAt;
        }

        public void setCreatedAt(LocalDateTime createdAt) {
            this.createdAt = createdAt;
        }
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
    public record SessionItemVO(String id, String title,
                                Long createdAt,   // 毫秒时间戳
                                Long updatedAt) { // 毫秒时间戳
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
     * images 只带文件名（不含图片内容），图片本体仍走 /api/chat/attachments 按需取。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record HistoryMessageVO(String role, String content, String ts, String id, String parentId,
                                   List<SourceVO> sources, UsageVO usage, List<String> images) {
    }

    /**
     * 工具权限条目。
     */
    public record ToolVO(String tool, String description, Boolean allowed,
                         Set<String> allowUsers, Set<String> allowGroups) {
    }
}
