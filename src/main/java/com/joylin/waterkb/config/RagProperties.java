package com.joylin.waterkb.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * RAG 相关可调参数，全部外置到 application.yml 的 rag 前缀下。
 */
@ConfigurationProperties(prefix = "rag")
public class RagProperties {

    /**
     * 检索返回的相似片段数 Top-K
     */
    private int topK = 5;

    /**
     * 相似度阈值：低于该值的片段直接丢弃，防止低相关内容诱导模型幻觉
     */
    private double similarityThreshold = 0.4;

    /**
     * 单个切片最大字符数
     */
    private int chunkMaxChars = 600;

    /**
     * 相邻切片重叠字符数
     */
    private int chunkOverlap = 100;

    /**
     * 拼入 Prompt 的历史对话轮数（一轮 = 用户一问 + 助手一答）
     */
    private int historyMaxTurns = 6;

    /**
     * Redis 历史记录最多保留条数（超出后从头部裁剪）
     */
    private int historyMaxEntries = 40;

    /**
     * Redis 历史过期时间（小时）
     */
    private int historyTtlHours = 24;

    /**
     * 历史对话在整段 prompt 中允许占的字符预算比例（再除以 1.5 折算 token）。
     * 从 0.2 放宽到 0.6：让历史能真实增长、占用率能涨到压缩阈值，
     * 否则圆环永远上不去、压缩功能形同虚设。
     */
    private double historyBudgetRatio = 0.6;

    /**
     * 上下文压缩总开关。关闭时保持原有的硬截断行为（旧历史直接不送模型，不做摘要）。
     */
    private boolean contextCompressionEnabled = false;

    /**
     * 触发压缩的阈值：历史字符数达到「历史预算 × 该比例」时才启动压缩。
     * 0.8 表示用到八成就开始，留出余量，避免每次都压。
     */
    private double contextCompressionThreshold = 0.8;

    /**
     * 压缩时保护最近多少轮原文不参与摘要（一轮=用户一问+助手一答）。
     * 业务问答的关键数值多在最近几轮，摘要会丢细节，所以这几轮必须原样保留。
     */
    private int contextCompressionProtectedTurns = 4;

    /**
     * 摘要调用超时（毫秒）。超时即降级为硬截断，不阻塞问答主链路。
     */
    private int contextCompressionTimeoutMs = 8000;

    /**
     * 流式回答整体超时（秒）
     */
    private int streamTimeoutSeconds = 60;

    /**
     * 熔断阈值：连续失败多少次后打开熔断
     */
    private int breakerFailureThreshold = 3;

    /**
     * 熔断打开后多少秒内直接降级（半开重试等待期）
     */
    private int breakerOpenSeconds = 30;

    /**
     * RAG 系统提示词模板位置（classpath 资源）
     */
    private String ragSystemPrompt = "classpath:prompts/rag-system.st";

    /**
     * 向量化入库单批最大条数。
     * DashScope text-embedding-v3 接口限制单次请求不超过 10 条文本，
     * 超过会报 "batch size is invalid, it should not be larger than 10"，
     * 所以入库时按此值分批调用。
     */
    private int embeddingBatchSize = 10;

    /**
     * 支持视觉（识图）的模型标识关键字列表。用户附图时，按当前模型名是否命中任一关键字判断能否识图：
     * 命中则把图片送入模型，未命中则直接返回「当前模型不支持识图」的明确提示，避免纯文本模型静默丢弃图片、
     * 或说出「我无法识别图片」这类含糊回答。关键字匹配模型名下转小写后的包含关系，可按实际接入模型在 yml 里增删。
     */
    private java.util.List<String> visionModelKeywords = java.util.List.of(
            "qwen-vl", "qwen2-vl", "qwen2.5-vl", "qwen3-vl", "qvq",
            "gpt-4o", "gpt-4.1", "gpt-4.5", "claude", "gemini", "glm-4v", "internvl");

    /**
     * 获取支持视觉的模型标识关键字列表。
     */
    public java.util.List<String> getVisionModelKeywords() {
        return visionModelKeywords;
    }

    /**
     * 设置支持视觉的模型标识关键字列表。
     */
    public void setVisionModelKeywords(java.util.List<String> visionModelKeywords) {
        this.visionModelKeywords = visionModelKeywords;
    }

    /**
     * 获取TopK。
     */
    public int getTopK() {
        return topK;
    }
    /**
     * 设置TopK。
     */
    public void setTopK(int topK) {
        this.topK = topK;
    }

    /**
     * 获取SimilarityThreshold。
     */
    public double getSimilarityThreshold() {
        return similarityThreshold;
    }
    /**
     * 设置SimilarityThreshold。
     */
    public void setSimilarityThreshold(double similarityThreshold) {
        this.similarityThreshold = similarityThreshold;
    }

    /**
     * 获取ChunkMaxChars。
     */
    public int getChunkMaxChars() {
        return chunkMaxChars;
    }
    /**
     * 设置ChunkMaxChars。
     */
    public void setChunkMaxChars(int chunkMaxChars) {
        this.chunkMaxChars = chunkMaxChars;
    }

    /**
     * 获取ChunkOverlap。
     */
    public int getChunkOverlap() {
        return chunkOverlap;
    }
    /**
     * 设置ChunkOverlap。
     */
    public void setChunkOverlap(int chunkOverlap) {
        this.chunkOverlap = chunkOverlap;
    }

    /**
     * 获取HistoryMaxTurns。
     */
    public int getHistoryMaxTurns() {
        return historyMaxTurns;
    }
    /**
     * 设置HistoryMaxTurns。
     */
    public void setHistoryMaxTurns(int historyMaxTurns) {
        this.historyMaxTurns = historyMaxTurns;
    }

    /**
     * 获取HistoryMaxEntries。
     */
    public int getHistoryMaxEntries() {
        return historyMaxEntries;
    }
    /**
     * 设置HistoryMaxEntries。
     */
    public void setHistoryMaxEntries(int historyMaxEntries) {
        this.historyMaxEntries = historyMaxEntries;
    }

    /**
     * 获取HistoryTtlHours。
     */
    public int getHistoryTtlHours() {
        return historyTtlHours;
    }
    /**
     * 设置HistoryTtlHours。
     */
    public void setHistoryTtlHours(int historyTtlHours) {
        this.historyTtlHours = historyTtlHours;
    }

    /**
     * 获取StreamTimeoutSeconds。
     */
    public int getStreamTimeoutSeconds() {
        return streamTimeoutSeconds;
    }
    /**
     * 设置StreamTimeoutSeconds。
     */
    public void setStreamTimeoutSeconds(int streamTimeoutSeconds) {
        this.streamTimeoutSeconds = streamTimeoutSeconds;
    }

    /**
     * 获取BreakerFailureThreshold。
     */
    public int getBreakerFailureThreshold() {
        return breakerFailureThreshold;
    }
    /**
     * 设置BreakerFailureThreshold。
     */
    public void setBreakerFailureThreshold(int breakerFailureThreshold) {
        this.breakerFailureThreshold = breakerFailureThreshold;
    }

    /**
     * 获取BreakerOpenSeconds。
     */
    public int getBreakerOpenSeconds() {
        return breakerOpenSeconds;
    }
    /**
     * 设置BreakerOpenSeconds。
     */
    public void setBreakerOpenSeconds(int breakerOpenSeconds) {
        this.breakerOpenSeconds = breakerOpenSeconds;
    }

    /**
     * 获取HistoryBudgetRatio。
     */
    public double getHistoryBudgetRatio() {
        return historyBudgetRatio;
    }

    /**
     * 设置HistoryBudgetRatio。
     */
    public void setHistoryBudgetRatio(double historyBudgetRatio) {
        this.historyBudgetRatio = historyBudgetRatio;
    }

    /**
     * 获取ContextCompressionEnabled。
     */
    public boolean isContextCompressionEnabled() {
        return contextCompressionEnabled;
    }

    /**
     * 设置ContextCompressionEnabled。
     */
    public void setContextCompressionEnabled(boolean contextCompressionEnabled) {
        this.contextCompressionEnabled = contextCompressionEnabled;
    }

    /**
     * 获取ContextCompressionThreshold。
     */
    public double getContextCompressionThreshold() {
        return contextCompressionThreshold;
    }

    /**
     * 设置ContextCompressionThreshold。
     */
    public void setContextCompressionThreshold(double contextCompressionThreshold) {
        this.contextCompressionThreshold = contextCompressionThreshold;
    }

    /**
     * 获取ContextCompressionProtectedTurns。
     */
    public int getContextCompressionProtectedTurns() {
        return contextCompressionProtectedTurns;
    }

    /**
     * 设置ContextCompressionProtectedTurns。
     */
    public void setContextCompressionProtectedTurns(int contextCompressionProtectedTurns) {
        this.contextCompressionProtectedTurns = contextCompressionProtectedTurns;
    }

    /**
     * 获取ContextCompressionTimeoutMs。
     */
    public int getContextCompressionTimeoutMs() {
        return contextCompressionTimeoutMs;
    }

    /**
     * 设置ContextCompressionTimeoutMs。
     */
    public void setContextCompressionTimeoutMs(int contextCompressionTimeoutMs) {
        this.contextCompressionTimeoutMs = contextCompressionTimeoutMs;
    }

    /**
     * 获取RagSystemPrompt。
     */
    public String getRagSystemPrompt() {
        return ragSystemPrompt;
    }
    /**
     * 设置RagSystemPrompt。
     */
    public void setRagSystemPrompt(String ragSystemPrompt) {
        this.ragSystemPrompt = ragSystemPrompt;
    }

    /**
     * 获取EmbeddingBatchSize。
     */
    public int getEmbeddingBatchSize() {
        return embeddingBatchSize;
    }
    /**
     * 设置EmbeddingBatchSize。
     */
    public void setEmbeddingBatchSize(int embeddingBatchSize) {
        this.embeddingBatchSize = embeddingBatchSize;
    }
}
