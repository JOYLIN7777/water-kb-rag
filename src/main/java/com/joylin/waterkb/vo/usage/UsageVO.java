package com.joylin.waterkb.vo.usage;

import com.fasterxml.jackson.annotation.JsonInclude;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 用量统计出参。
 */
public final class UsageVO {

    private UsageVO() {
    }

    /**
     * 汇总指标。
     */
    public record TotalsVO(Long todayRequests, Long todayTokens, Long monthRequests, Long monthTokens) {
    }

    /**
     * 按模型的用量，由 MyBatis 直接映射。
     */
    public static class ModelRowVO {

        private String model;
        private Long requests;
        private Long inputTokens;
        private Long outputTokens;

        public ModelRowVO() {
        }

        public ModelRowVO(String model, Long requests, Long inputTokens, Long outputTokens) {
            this.model = model;
            this.requests = requests;
            this.inputTokens = inputTokens;
            this.outputTokens = outputTokens;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public Long getRequests() {
            return requests;
        }

        public void setRequests(Long requests) {
            this.requests = requests;
        }

        public Long getInputTokens() {
            return inputTokens;
        }

        public void setInputTokens(Long inputTokens) {
            this.inputTokens = inputTokens;
        }

        public Long getOutputTokens() {
            return outputTokens;
        }

        public void setOutputTokens(Long outputTokens) {
            this.outputTokens = outputTokens;
        }
    }

    /**
     * 单次调用记录，由 MyBatis 直接映射。
     */
    public static class RecordVO {

        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
        private LocalDateTime ts;
        private String user;
        private String model;
        private Long promptTokens;
        private Long completionTokens;
        private Long totalTokens;
        private Long durationMs;
        private String sessionId;
        private String question;

        public RecordVO() {
        }

        public LocalDateTime getTs() {
            return ts;
        }

        public void setTs(LocalDateTime ts) {
            this.ts = ts;
        }

        public String getUser() {
            return user;
        }

        public void setUser(String user) {
            this.user = user;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public Long getPromptTokens() {
            return promptTokens;
        }

        public void setPromptTokens(Long promptTokens) {
            this.promptTokens = promptTokens;
        }

        public Long getCompletionTokens() {
            return completionTokens;
        }

        public void setCompletionTokens(Long completionTokens) {
            this.completionTokens = completionTokens;
        }

        public Long getTotalTokens() {
            return totalTokens;
        }

        public void setTotalTokens(Long totalTokens) {
            this.totalTokens = totalTokens;
        }

        public Long getDurationMs() {
            return durationMs;
        }

        public void setDurationMs(Long durationMs) {
            this.durationMs = durationMs;
        }

        public String getSessionId() {
            return sessionId;
        }

        public void setSessionId(String sessionId) {
            this.sessionId = sessionId;
        }

        public String getQuestion() {
            return question;
        }

        public void setQuestion(String question) {
            this.question = question;
        }
    }

    /**
     * 用量总览。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SummaryVO(TotalsVO totals, List<ModelRowVO> models, Boolean configured, Boolean localDrill,
                            TotalsVO localTotals, String hint, String scope, String scopeLabel) {
    }

    /**
     * 调用明细分页。
     */
    public record RecordsVO(List<RecordVO> records, Long count, Long total, Integer pageNum, Integer pageSize,
                            String scope, String source, String scopeLabel) {
    }
}
