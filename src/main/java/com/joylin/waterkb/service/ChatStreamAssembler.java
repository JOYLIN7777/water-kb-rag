package com.joylin.waterkb.service;

import com.joylin.waterkb.common.exception.BizException;
import com.joylin.waterkb.config.RagProperties;
import com.joylin.waterkb.model.ModelConfig;
import com.joylin.waterkb.security.UserContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.content.Media;
import org.springframework.ai.document.Document;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Service;
import org.springframework.util.MimeTypeUtils;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * 流式回答组装。
 */
@Service
public class ChatStreamAssembler {

    private static final Logger log = LoggerFactory.getLogger(ChatStreamAssembler.class);

    private final ModelRegistry modelRegistry;
    private final Text2SqlTool text2SqlTool;
    private final FixedSqlToolService fixedSqlToolService;
    private final LlmCircuitBreaker breaker;
    private final RagProperties props;
    private final UserMemoryService userMemoryService;

    public ChatStreamAssembler(ModelRegistry modelRegistry, Text2SqlTool text2SqlTool,
                               FixedSqlToolService fixedSqlToolService, LlmCircuitBreaker breaker,
                               RagProperties props, UserMemoryService userMemoryService) {
        this.modelRegistry = modelRegistry;
        this.text2SqlTool = text2SqlTool;
        this.fixedSqlToolService = fixedSqlToolService;
        this.breaker = breaker;
        this.props = props;
        this.userMemoryService = userMemoryService;
    }

    /**
     * 构建模型输出的token流。
     */
    public Flux<String> buildTokens(String question, String systemPrompt, StringBuilder answerBuf,
                                    boolean[] degraded, List<Document> hits, AtomicReference<Usage> usageRef,
                                    AtomicReference<int[]> ctxCharsRef, AtomicReference<Boolean> usedToolRef,
                                    Long modelId, ModelConfig healthy, List<String> images,
                                    java.util.concurrent.atomic.AtomicReference<String> memorySavedRef) {
        ChatClient chatClient;
        ModelConfig chosen = healthy;
        // 附图诊断：用户带了图但当前模型不支持视觉时，直接给明确提示。
        // 否则纯文本模型会静默丢图，再说出「我无法识别图片」这种含糊回答，用户以为是系统坏了。
        // 放在构建 ChatClient 之前，省掉无用的工具注册与模型构建；degraded 标记使本轮不计用量、不计熔断成功。
        if (hasImageData(images) && !isVisionModel(chosen)) {
            String tip = "当前所选对话模型不支持识别图片。请在输入框上方的模型选择里切换到支持识图的模型"
                    + "（例如 qwen3-vl-plus），再重新发送这张图片；或联系管理员在「模型设置」中启用视觉模型。";
            degraded[0] = true;
            answerBuf.append(tip);
            return Flux.just(tip);
        }
        try {
            if (chosen == null || !chosen.isEnabled()) {
                throw BizException.badRequest("所选 CHAT 模型不可用");
            }
            final UserContext.CurrentUser principal = UserContext.get();
            ToolCallback[] fixedCallbacks = fixedSqlToolService.toolCallbacks(principal, usedToolRef);
            ToolCallback wrappedSql = FunctionToolCallback.builder("queryHydrologyData",
                    (Function<Map<String, Object>, String>) args ->
                            UserContext.callWith(principal, () -> {
                                usedToolRef.set(Boolean.TRUE);
                                return text2SqlTool.queryHydrologyData(
                                        String.valueOf(args.getOrDefault("question", "")));
                            }))
                    .description("根据用户问题生成只读SQL查询水文数据库（水位、流量、预报数据），返回真实查询结果。"
                            + "当用户询问具体水库/站点的实时或历史水位、流量、预报值时调用。只支持SELECT查询，不能修改数据。")
                    .inputType(Map.class)
                    .inputSchema("{\"type\":\"object\",\"properties\":{\"question\":{\"type\":\"string\","
                            + "\"description\":\"用户的原始问题\"}},\"required\":[\"question\"]}")
                    .build();
            // save_memory：用户明确要求「记住/以后都这样」时调用。
            // 写入由后端确定性落库，不靠模型口头承诺；结果写入 memorySavedRef 由 done 事件带回前端刷新。
            // 注意：不设置 usedToolRef——记忆与知识库引用无关，不能触发前端隐藏引用片段。
            ToolCallback saveMemory = FunctionToolCallback.builder("save_memory",
                    (Function<Map<String, Object>, String>) args ->
                            UserContext.callWith(principal, () -> {
                                String content = String.valueOf(args.getOrDefault("content", ""));
                                UserMemoryService.SaveResult result = userMemoryService.save(content);
                                if (result.ok()) {
                                    memorySavedRef.set(result.message());
                                }
                                return result.message();
                            }))
                    .description("把用户要求记住的内容存入个人记忆，跨会话长期生效。"
                            + "仅当用户明确说「记住」「记一下」「以后都这样」「写入记忆」这类要求时调用；"
                            + "把要记住的规则原文放进 content。不要在没有这类明确要求时调用。"
                            + "调用后如实告诉用户结果，不要声称已写入但实际未调用本工具。")
                    .inputType(Map.class)
                    .inputSchema("{\"type\":\"object\",\"properties\":{\"content\":{\"type\":\"string\","
                            + "\"description\":\"要记住的要求原文，50-500字\"}},\"required\":[\"content\"]}")
                    .build();
            ToolCallback[] wrapped = {wrappedSql, saveMemory};
            ToolCallback[] all = Stream.concat(Arrays.stream(wrapped),
                    Arrays.stream(fixedCallbacks)).toArray(ToolCallback[]::new);
            int toolsChars = 0;
            for (ToolCallback cb : all) {
                try {
                    toolsChars += String.valueOf(cb.getToolDefinition().description()).length();
                    toolsChars += String.valueOf(cb.getToolDefinition().inputSchema()).length();
                } catch (Exception e) {
                    log.warn("统计工具schema字符数失败：{}", e.getMessage());
                }
            }
            int[] prev = ctxCharsRef.get();
            ctxCharsRef.set(new int[]{prev[0], prev[1], prev[2], prev[3], toolsChars});
            chatClient = modelRegistry.chatClientFor(chosen, new Object[0], all);
        } catch (Exception ex) {
            breaker.recordFailure();
            if (chosen != null && chosen.getId() != null) {
                modelRegistry.markFailure(chosen.getId());
            }
            degraded[0] = true;
            log.error("Chat 模型构建失败：{}", ex.getMessage());
            String fallback = modelErrorMessage("模型配置异常，无法生成回答，请联系管理员检查模型设置");
            answerBuf.append(fallback);
            return Flux.just(fallback);
        }
        final UserContext.CurrentUser principal = UserContext.get();
        List<Media> media = imageMedia(images);
        // 附图时在正文前加一句引导：明确这 N 张是「用户本轮附图」，不是知识库里的切片，
        // 让模型愿意先看图再作答（否则纯文字约束会把模型催眠成「我无法识别图片」）。
        final String userText = media.isEmpty() ? question
                : "【本轮附图】用户随问题附带了 " + media.size() + " 张图片，请先识别图片中可见的内容，"
                        + "再结合下面的问题与知识库上下文作答。\n" + question;
        return chatClient.prompt()
                .system(systemPrompt)
                .user(u -> {
                    u.text(userText);
                    if (!media.isEmpty()) {
                        u.media(media.toArray(new Media[0]));
                    }
                })
                .stream()
                .chatResponse()
                .timeout(Duration.ofSeconds(isInternalModel(chosen) ? 10 : props.getStreamTimeoutSeconds()))
                .doOnNext(resp -> {
                    if (resp.getResult() != null && resp.getResult().getOutput() != null
                            && resp.getResult().getOutput().getText() != null) {
                        answerBuf.append(resp.getResult().getOutput().getText());
                    }
                    if (resp.getMetadata() != null && resp.getMetadata().getUsage() != null
                            && resp.getMetadata().getUsage().getTotalTokens() != null
                            && resp.getMetadata().getUsage().getTotalTokens() > 0) {
                        usageRef.set(resp.getMetadata().getUsage());
                    }
                })
                .map(resp -> (resp.getResult() != null && resp.getResult().getOutput() != null
                        && resp.getResult().getOutput().getText() != null)
                        ? resp.getResult().getOutput().getText() : "")
                .onErrorResume(ex -> {
                    breaker.recordFailure();
                    if (chosen != null && chosen.getId() != null) {
                        modelRegistry.markFailure(chosen.getId());
                    }
                    degraded[0] = true;
                    log.error("模型调用失败：{}", ex.getMessage());
                    boolean timedOut = ex instanceof TimeoutException
                            || String.valueOf(ex.getMessage()).contains("Did not observe any item");
                    String fallback = timedOut && isInternalModel(chosen)
                            ? modelErrorMessage("内网模型不可达，请检查内网连接或模型服务状态")
                            : modelErrorMessage("模型服务异常，本次回答生成失败，请稍后重试");
                    answerBuf.setLength(0);
                    answerBuf.append(fallback);
                    return Flux.just(fallback);
                });
    }

    /**
     * 模型异常提示。
     */
    public String modelErrorMessage(String message) {
        return "【模型异常】" + message;
    }

    /**
     * 是否带了有效的图片 data URL（用于附图诊断，避免无图时误判）。
     */
    private static boolean hasImageData(List<String> images) {
        if (images == null || images.isEmpty()) {
            return false;
        }
        return images.stream().anyMatch(s -> s != null && s.startsWith("data:image/"));
    }

    /**
     * 当前模型是否支持视觉：模型名小写后命中任一配置关键字即视为支持。
     * 关键字可在 application.yml 的 rag.vision-model-keywords 增删，无需改代码。
     */
    private boolean isVisionModel(ModelConfig config) {
        if (config == null || config.getModel() == null) {
            return false;
        }
        String name = config.getModel().toLowerCase(java.util.Locale.ROOT);
        for (String keyword : props.getVisionModelKeywords()) {
            if (keyword != null && !keyword.isBlank()
                    && name.contains(keyword.toLowerCase(java.util.Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 图片解码为模型可用的媒体对象。
     */
    private List<Media> imageMedia(List<String> images) {
        List<Media> media = new ArrayList<>();
        if (images == null || images.isEmpty()) {
            return media;
        }
        int limit = Math.min(images.size(), 4);
        for (int i = 0; i < limit; i++) {
            String dataUrl = images.get(i);
            if (dataUrl == null || !dataUrl.startsWith("data:image/")) {
                continue;
            }
            int comma = dataUrl.indexOf(',');
            if (comma < 0) {
                continue;
            }
            String mime = dataUrl.substring(5, dataUrl.indexOf(';'));
            try {
                byte[] bytes = Base64.getDecoder().decode(dataUrl.substring(comma + 1));
                if (bytes.length > 5 * 1024 * 1024) {
                    log.warn("图片超过 5MB，已跳过：第 {} 张", i + 1);
                    continue;
                }
                media.add(new Media(MimeTypeUtils.parseMimeType(mime), new ByteArrayResource(bytes)));
            } catch (Exception e) {
                log.warn("图片解析失败，已跳过：第 {} 张", i + 1);
            }
        }
        return media;
    }

    /**
     * 是否内网模型。
     */
    public static boolean isInternalModel(ModelConfig config) {
        if (config == null || config.getBaseUrl() == null) {
            return false;
        }
        String url = config.getBaseUrl().toLowerCase();
        return !url.contains("dashscope") && !url.contains("openai.com");
    }
}
