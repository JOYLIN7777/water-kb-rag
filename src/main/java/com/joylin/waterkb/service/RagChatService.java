package com.joylin.waterkb.service;

import com.joylin.waterkb.security.UserContext;
import com.joylin.waterkb.vo.ContextWindowVO;

import com.joylin.waterkb.common.exception.BizException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.joylin.waterkb.common.ConversationContextResolver;
import com.joylin.waterkb.config.RagProperties;
import com.joylin.waterkb.mapper.ConversationTreeStore;

import com.joylin.waterkb.model.TreeNode;
import com.joylin.waterkb.model.ModelConfig;
import com.joylin.waterkb.mapper.ModelConfigRepository;
import com.joylin.waterkb.service.ModelRegistry;
import com.joylin.waterkb.service.LlmCircuitBreaker;
import com.joylin.waterkb.service.ToolPermissionRegistry;
import com.joylin.waterkb.mapper.UsageRecorder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import com.joylin.waterkb.mapper.VectorStoreAdminRepository;

import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.stream.Stream;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * RAG 问答核心服务：检索 → 拼装 Prompt → 流式生成（含熔断降级）。
 */
@Service
public class RagChatService {

    private static final Logger log = LoggerFactory.getLogger(RagChatService.class);

    /**
     * 水文站点名匹配模式。
     */
    private static final Pattern STATION_PATTERN =
            Pattern.compile("([\\u4e00-\\u9fa5]{2,10}(?:水库|水闸|泵站|水文站))");

    private final ChatSuggestionService suggestionService;
    private final ModelRegistry modelRegistry;
    private final ModelConfigRepository modelConfigRepository;
    private final ConversationTreeStore historyStore;
    private final PromptTemplateLoader promptLoader;
    private final LlmCircuitBreaker breaker;
    private final RagProperties props;
    private final ObjectMapper objectMapper;
    private final UsageRecorder usageRecorder;
    private final ChatRetrievalService retrieval;
    private final ChatWindowService windowService;

    private final Text2SqlTool text2SqlTool;
    private final FixedSqlToolService fixedSqlToolService;
    private final ToolPermissionRegistry toolPermissions;

    public RagChatService(ModelRegistry modelRegistry,
                          Text2SqlTool text2SqlTool,
                          FixedSqlToolService fixedSqlToolService,
                          ToolPermissionRegistry toolPermissions,
                          ConversationTreeStore historyStore,
                          PromptTemplateLoader promptLoader,
                          LlmCircuitBreaker breaker,
                          RagProperties props,
                          ObjectMapper objectMapper,
                          ModelConfigRepository modelConfigRepository,
                          UsageRecorder usageRecorder,
                          ChatRetrievalService retrieval,
                          ChatWindowService windowService,
                          ChatSuggestionService suggestionService) {
        this.suggestionService = suggestionService;
        this.modelRegistry = modelRegistry;
        this.modelConfigRepository = modelConfigRepository;
        this.text2SqlTool = text2SqlTool;
        this.fixedSqlToolService = fixedSqlToolService;
        this.toolPermissions = toolPermissions;
        this.historyStore = historyStore;
        this.promptLoader = promptLoader;
        this.breaker = breaker;
        this.props = props;
        this.objectMapper = objectMapper;
        this.usageRecorder = usageRecorder;
        this.retrieval = retrieval;
        this.windowService = windowService;
        // 不在构造时固定 ChatClient：每次问答从 ModelRegistry 取当前激活模型，
        // 这样管理页切换模型后无需重启容器即可生效。
    }

    /**
     * RAG 问答主链路，返回 SSE 事件流。
     */
    public Flux<ServerSentEvent<String>> chatStream(String sessionId, String question, String parentId, Long modelId) {
        return chatStream(sessionId, question, parentId, modelId, List.of());
    }

    public Flux<ServerSentEvent<String>> chatStream(String sessionId, String question, String parentId, Long modelId,
                                                    List<String> images) {
        // 同步捕获身份快照：SSE 的 doFinally 在 Reactor 异步线程执行，
        // 那时 Filter 已 clear ThreadLocal，直接读会拿到 anonymous/default（多租户串台）。
        final String tenantAtStart = UserContext.get().tenantId();
        final String userAtStart = UserContext.get().userId();
        final long startAt = System.currentTimeMillis();
        final AtomicReference<Usage> usageRef = new AtomicReference<>();
        // 本轮上下文各部分的字符数，done 时按模型真实 promptTokens 占比拆成 token 分解
        final AtomicReference<int[]> ctxCharsRef = new AtomicReference<>(new int[5]);
        // 本轮是否调用了真实数据工具：用了工具就等于答案来自数据库，不该再显示知识库引用片段
        final AtomicReference<Boolean> usedToolRef = new AtomicReference<>(Boolean.FALSE);

        // ===== 阶段 0：先取历史，用于消解「需要/继续/展开」这类简短确认 =====
        // 用户答「需要」时若直接拿这两个字去检索，知识库必然检索不到，模型便答非所问。
        // 必须先用上一轮的核心议题改写检索词，并把「用户在确认上一轮提议」注入 prompt。
        // 历史轮数按所选模型的上下文窗口动态算：窗口越大带的历史越多，
        // 不再用固定的 history-max-turns（32K 和 256K 带一样多是浪费）。
        int windowTokens = windowService.resolveWindowTokens(modelId);
        String history = historyChainText(sessionId, parentId, windowTokens);
        boolean bareConfirm = ConversationContextResolver.isBareConfirmation(question);
        String retrievalQuery = bareConfirm ? ConversationContextResolver.rewriteQuery(question, history) : question;
        if (bareConfirm && !retrievalQuery.equals(question)) {
            // 用户问题属业务敏感内容：只记长度，不记原文（排障可用 requestId 关联审计）
            log.info("简短确认问题，检索词改写：原问题{}字 → 上一轮议题{}字", question.length(), retrievalQuery.length());
        }

        // ===== 阶段 1：相似度检索 =====
        // ES 混合检索内部会先把问题交给 EmbeddingModel 向量化，再跑 BM25+kNN+RRF
        // 检索失败不阻塞问答：降级为"无资料"模式，按 prompt 第1条对知识库类问题明确拒答，
        // 绝不让模型仅凭自身知识作答（有权限隔离，无权限用户看到内容=越权泄露）
        final List<Document> hits = retrieval.retrieve(retrievalQuery);

        // ===== 阶段 2：拼装知识库上下文 =====
        // "有哪些文档"是元问题：语义检索只会命中少数最相关切片，回答会漏掉大部分文件。
        // 这类问题改注入当前权限可见的完整文档清单，让模型按真实清单作答。
        String context;
        if (retrieval.isDocumentListQuestion(question)) {
            context = retrieval.documentListContext();
        } else {
            // 没有任何可见资料：注入硬指令，强制模型对知识库类问题拒答，禁止用自身知识编造
            context = hits.isEmpty()
                    ? "【知识库检索结果：空】当前用户可见范围内没有任何相关资料。严格按回答要求第1条：涉及具体工程/水库/站点/规程/参数/数据/业务流程的知识库类问题，一律回答「当前知识库中没有相关资料，无法回答该问题」，严禁基于通用知识或自身记忆作答。"
                    : retrieval.formatContext(hits);
        }

        // ===== 阶段 4：渲染外置 Prompt 模板 =====
        // parentId=null 走当前 head；传历史节点则从该点分叉，只带它的祖先链，
        // 兄弟分支的消息不会串进 Prompt——这是 fork 的语义基础。
        String systemPrompt = promptLoader.render(props.getRagSystemPrompt(),
                Map.of("context", context, "history", history));
        // 用户答「需要」确认上一轮的工具提议：模型不会自动把这种短句关联到工具调用，
        // 这里显式注入一条强指令，并在后端确定性执行工具——模型是否"听话"不再影响查询结果。
        systemPrompt = applyToolConfirmation(systemPrompt, question, history);
        // 非水情场景的简短确认（如"上一轮问要不要生成代码，用户答需要"）：
        // 补通用指令，让模型接着上一轮的议题回答，不要把"需要"当独立问题重新检索。
        if (bareConfirm && !retrievalQuery.equals(question)) {
            systemPrompt += "\n\n【多轮确认】用户刚才的「" + question + "」是在确认上一轮的提议，"
                    + "上一轮议题是「" + retrievalQuery + "」。请基于【历史对话】紧接着完成上一轮答应做的事，"
                    + "不要把它当成独立的新问题，也不要回答「知识库中未找到相关内容」。";
        }

        // 前置 sources 事件：前端可展示"本次回答引用了哪些片段"
        String sourcesJson = retrieval.toSourcesJson(hits);

        // 统计本轮上下文构成字符数：系统提示词 / 对话历史 / 检索片段 / 当前问题 / 工具schema。
        // 工具 schema 长度在 buildTokens 里才算得出，这里先给估算，done 时再精确覆盖。
        int sysChars = systemPrompt == null ? 0 : systemPrompt.length();
        int ctxChars = context == null ? 0 : context.length();
        int hisChars = history == null ? 0 : history.length();
        int qChars = question == null ? 0 : question.length();
        ctxCharsRef.set(new int[]{sysChars - ctxChars - hisChars, hisChars, ctxChars, qChars, 0});

        // ===== 阶段 5：流式生成（超时 / 异常 → 熔断计数 + 降级） =====
        // 关键时序：历史落库必须在 done 事件【之前】完成。
        // 之前放在 doFinally 里，而 Reactor 的 concatWith 会先订阅并发出 done，
        // 再回调 doFinally——前端收到 done 立刻切会话时历史还没写，回来就空了。
        // 现在所有分支统一走下面的 persist Mono，done 在其后发出。
        StringBuilder answerBuf = new StringBuilder();
        boolean[] degraded = {false};
        Flux<String> tokens;

        // 先按健康状态挑一个可用模型；某个模型失败会被标记跳过，自动切到下一个，
        // 不再出现「内网模型不通 → 全局熔断 → 健康模型也用不了」。
        ModelConfig healthy = modelRegistry.firstHealthyChat(modelId);
        if (healthy == null) {
            degraded[0] = true;
            String fallback = modelErrorMessage("所有对话模型暂时不可用，请检查模型配置或稍后重试");
            answerBuf.append(fallback);
            tokens = Flux.just(fallback);
        } else {
            // 每次调用动态取当前激活的 Chat 模型（含 Tool Calling 工具注册）
            tokens = buildTokens(question, systemPrompt, answerBuf, degraded, hits, usageRef, ctxCharsRef, usedToolRef, modelId, healthy, images);
        }

        // 统一收尾：先落库（同步、可观测），再发 done。所有分支（正常/熔断/降级）都经过这里。
        // 落库异常必须自己吃掉：SSE 响应已以 text/event-stream 提交，一旦异常外溢到
        // Spring MVC 的 @ExceptionHandler，容器会试图写 JSON 错误体而触发
        // "getOutputStream() has already been called"，最后粗暴关闭连接，浏览器显示 network error。
        // 收尾同时把本次消耗（usage/耗时）序列化进 done 载荷——落库与回显用同一份数据，
        // 保证"页面显示的 token"与"用量统计里的 token"永远对得上。
        // persisted 防重复写：正常完成与"客户端中断补写"只能发生一个
        // （用户点停止时 doOnCancel 补落库，恰在 persistThenDone 执行后取消时不重复）。
        AtomicBoolean persisted = new AtomicBoolean(false);
        Mono<String> persistThenDone = Mono.fromCallable(() -> {
            if (!persisted.compareAndSet(false, true)) {
                return "[DONE]";
            }
            if (!degraded[0]) {
                breaker.recordSuccess();
                if (healthy != null && healthy.getId() != null) {
                    modelRegistry.markSuccess(healthy.getId());
                }
            }
            long durationMs = System.currentTimeMillis() - startAt;

            // 先把本轮消耗算出来，再落库。两个用途共用这一份数据：
            // ① model_usage 逐条记录（用量页点总量钻到每一次提问）；
            // ② 写进 assistant 节点（切会话/换浏览器重看历史，"本次 N tokens"才不会消失）。
            // 之前先落库后算用量，节点里就没这个字段，回看历史全靠前端内存，一切会话就没了。
            Map<String, Object> usage = null;
            if (!degraded[0]) {
                Usage u = usageRef.get();
                int promptTokens = u == null || u.getPromptTokens() == null ? 0 : u.getPromptTokens();
                int completionTokens = u == null || u.getCompletionTokens() == null ? 0 : u.getCompletionTokens();
                int totalTokens = u == null || u.getTotalTokens() == null
                        ? promptTokens + completionTokens : u.getTotalTokens();
                String model = activeChatModelName(modelId);
                usageRecorder.record(userAtStart, model, promptTokens, completionTokens, durationMs,
                        sessionId, question, tenantAtStart);
                usage = new LinkedHashMap<>();
                usage.put("promptTokens", promptTokens);
                usage.put("completionTokens", completionTokens);
                usage.put("totalTokens", totalTokens);
                usage.put("model", model);
                usage.put("durationMs", durationMs);
                // 上下文构成分解：用真实 promptTokens 按字符占比拆分，总量与模型上报一致
                int[] chars = ctxCharsRef.get();
                long totalChars = 0;
                for (int c : chars) {
                    totalChars += Math.max(0, c);
                }
                Map<String, Object> breakdown = new LinkedHashMap<>();
                String[] keys = {"system", "history", "retrieval", "question", "tools"};
                if (totalChars > 0) {
                    for (int i = 0; i < keys.length; i++) {
                        breakdown.put(keys[i], Math.round(promptTokens * Math.max(0, chars[i]) * 1.0 / totalChars));
                    }
                }
                usage.put("contextBreakdown", breakdown);
                usage.put("usedTool", usedToolRef.get());
            }

            // 推荐追问走专用标记块：落库保留原始标记（含【推荐追问】块），
            // 前端渲染时 stripFollowUpBlock 剥正文、parseFollowUps 解析成可点击问题。
            // 之前只存剥离后的正文，导致切回历史会话时追问全部丢失。
            String answerForStore = answerBuf.toString();
            ChatSuggestionService.FollowUps followUps = degraded[0]
                    ? new ChatSuggestionService.FollowUps(answerForStore, List.of())
                    : suggestionService.extractFollowUps(answerForStore);
            // 无任何可见资料（拒答场景）：模型可能仍输出围绕具体主题的追问，
            // 点了还是答不出且暴露越权主题。强制换成引导性追问。
            if (hits.isEmpty() && !retrieval.isDocumentListQuestion(question)) {
                followUps = new ChatSuggestionService.FollowUps(answerForStore, List.of());
            }

            Map<String, Object> nodes = null;
            try {
                // 降级/熔断分支没有真实调用模型，检索片段只是"碰巧命中"而非本次回答依据，
                // 落库成引用会误导用户（截图里模型异常却挂着一堆来源）。异常时一律不落引用。
                List<Document> sourcesToSave = degraded[0] ? List.of() : hits;
                nodes = appendExchange(sessionId, tenantAtStart, userAtStart, parentId, question,
                        answerForStore, sourcesToSave, usage);
            } catch (Exception e) {
                log.error("对话历史落库失败（不影响本次回答）", e);
            }

            Map<String, Object> done = new LinkedHashMap<>();
            done.put("done", true);
            done.put("durationMs", durationMs);
            // 回传本轮两个节点的 id 与父节点：前端「从这里再问」要靠它定位父节点，
            // 否则刚问完的那一轮在页面上没有 id，只能等下次刷新会话才拿得到。
            if (nodes != null) {
                done.put("nodes", nodes);
            }
            // 模型偶尔输出空标记块，用检索到的文档主题生成兜底追问，保证回答末尾总有可点的问题
            List<String> questions = followUps.questions();
            if (!degraded[0] && questions.isEmpty()) {
                questions = suggestionService.fallbackFollowUps(question, hits);
            }
            if (!degraded[0] && !questions.isEmpty()) {
                done.put("suggestions", questions);
            }
            if (degraded[0]) {
                // 熔断/降级分支没有真实请求模型，不记用量、也不回消耗值
                // （回 0 会让用户误以为这次调用免费，属于数据失真）
                done.put("degraded", true);
            } else if (usage != null) {
                done.put("usage", usage);
            }
            try {
                return objectMapper.writeValueAsString(done);
            } catch (Exception e) {
                return "[DONE]";
            }
        });

        // ===== 阶段 6：包装成 SSE 事件流 =====
        // concatWith 是串行订阅：sources → 所有 message → persist 完成 → done
        // onErrorResume 是最后一道保险：任何残余异常都收敛成 done 事件，
        // 绝不让 onError 传播到 servlet 异步分发，避免连接被异常关闭。
        // doOnCancel 是「停止生成」的落库兜底：客户端中断 SSE 后整个 Flux 在此终止，
        // concatWith 里的 persistThenDone 不会再订阅——不补写的话这轮提问整体消失，
        // 页面只剩本地缓存撑着，刷新/切回就变成不完整状态。
        // 补写内容 = 提问 + 已生成的部分回答（文末标明是手动停止），不记用量。
        return Flux.just(sse("sources", sourcesJson))
                .concatWith(tokens.map(t -> sse("message", t)))
                .concatWith(persistThenDone.map(payload -> sse("done", payload)))
                .onErrorResume(ex -> {
                    log.error("SSE 流异常，已安全收尾", ex);
                    // 模型连接超时：把异常文案替换成用户能看懂的提示
                    if (ex instanceof TimeoutException ||
                            String.valueOf(ex.getMessage()).contains("Did not observe any item")) {
                        ModelConfig failed = healthy;
                        if (failed != null && isInternalModel(failed)) {
                            answerBuf.setLength(0);
                            answerBuf.append("【模型不可达】内网模型 ").append(failed.getBaseUrl())
                                    .append(" 连接超时，请检查内网连接或模型服务状态");
                        }
                    }
                    // 异常路径也必须落库：否则服务端没有这轮提问，前端只剩本地缓存，
                    // 一刷新就只剩空会话。与停止生成共用同一份兜底逻辑。
                    if (persisted.compareAndSet(false, true)) {
                        try {
                            String partial = answerBuf.toString();
                            String text = partial.isBlank()
                                    ? "（回答生成异常）"
                                    : partial + "（回答生成异常，以上为异常前已收到的部分）";
                            // 异常路径没有可靠回答，不落引用，避免"生成失败却挂着来源"
                            appendExchange(sessionId, tenantAtStart, userAtStart, parentId, question, text, List.of(), null);
                        } catch (Exception e) {
                            log.warn("异常后的部分落库失败：{}", e.getMessage());
                        }
                    }
                    // 把错误文案发给前端展示：否则用户只看到 sources 后就没了，不知道发生了什么
                    String shown = answerBuf.toString();
                    if (shown.isBlank()) {
                        shown = "（回答生成异常，请稍后重试）";
                    }
                    return Flux.concat(Flux.just(sse("message", shown)),
                            Flux.just(sse("done", "{\"done\":true,\"error\":true}")));
                })
                .doOnCancel(() -> {
                    if (!persisted.compareAndSet(false, true)) {
                        return;
                    }
                    try {
                        String partial = answerBuf.toString();
                        String text = partial.isBlank()
                                ? "（已手动停止生成）"
                                : partial + (partial.endsWith("…") ? "" : "……")
                                  + "（已手动停止生成，以上为停止前已收到的部分）";
                        appendExchange(sessionId, tenantAtStart, userAtStart, parentId, question, text, hits, null);
                    } catch (Exception e) {
                        log.warn("停止生成后的部分落库失败：{}", e.getMessage());
                    }
                });
    }

    /**
     * 首页推荐问题。
     */
    public List<String> suggestQuestions(String[] seeds, int count) {
        return suggestionService.suggestQuestions(seeds, count);
    }

    /**
     * 首页推荐问题，支持换一批。
     */
    public List<String> suggestQuestions(String[] seeds, int count, boolean refresh) {
        return suggestionService.suggestQuestions(seeds, count, refresh);
    }

    /**
     * 按任意查询取真实片段。
     */
    public List<Document> sampleChunks(String query, int topK) {
        return retrieval.sampleChunks(query, topK);
    }

    /**
     * 当前账号可见的知识库文档。
     */
    public List<Map<String, Object>> visibleDocuments() {
        return retrieval.visibleDocuments();
    }

    /**
     * 本次使用的对话模型名（用量记录用）：按次指定优先，否则当前激活；取不到回落 unknown
     */
    private String activeChatModelName(Long modelId) {
        try {
            ModelConfig c = modelId == null
                    ? modelConfigRepository.findActive("CHAT") : modelConfigRepository.findById(modelId);
            return c == null || c.getModel() == null ? "unknown" : c.getModel();
        } catch (Exception e) {
            return "unknown";
        }
    }

    /**
     * 是否内网模型。
     */
    private static boolean isInternalModel(ModelConfig c) {
        if (c == null || c.getBaseUrl() == null) {
            return false;
        }
        String url = c.getBaseUrl().toLowerCase();
        return !url.contains("dashscope") && !url.contains("openai.com");
    }

    /**
     * 构建模型输出的token流。
     */
    private Flux<String> buildTokens(String question, String systemPrompt, StringBuilder answerBuf,
                                     boolean[] degraded, List<Document> hits, AtomicReference<Usage> usageRef, AtomicReference<int[]> ctxCharsRef,
                                     AtomicReference<Boolean> usedToolRef,
                                     Long modelId, ModelConfig healthy, List<String> images) {
        ChatClient chatClient;
        ModelConfig chosen = healthy;
        try {
            if (chosen == null || !chosen.isEnabled()) {
                throw BizException.badRequest("所选 CHAT 模型不可用");
            }
            // 固定SQL工具（后台配置，优先）+ jdbc 通用查询工具。
            // 已移除模拟数据工具：实时水情必须来自真实水文数据库，查不到就如实说明。
            // @Tool 方法在 boundedElastic 线程执行，Filter 的 ThreadLocal 身份到不了那里；
            // 用 FunctionToolCallback 包一层，先把调用方身份注入执行线程再调原方法。
            final UserContext.CurrentUser principal =
                    UserContext.get();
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
            ToolCallback[] wrapped = { wrappedSql };
            ToolCallback[] all = Stream.concat(Arrays.stream(wrapped),
                    Arrays.stream(fixedCallbacks)).toArray(ToolCallback[]::new);
            // 工具 schema 也占上下文：把 description + inputSchema 的字符数计入分解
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
        // 工具调用在 boundedElastic 线程执行，Filter 写入的 ThreadLocal 身份到不了那里。
        // 订阅时把调用方身份快照注入执行线程，否则权限校验会把正常用户判为"未认证"。
        final UserContext.CurrentUser principal =
                UserContext.get();
        List<org.springframework.ai.content.Media> media = imageMedia(images);
        return chatClient.prompt()
                .system(systemPrompt)
                .user(u -> {
                    u.text(question);
                    if (!media.isEmpty()) {
                        u.media(media.toArray(new org.springframework.ai.content.Media[0]));
                    }
                })
                .stream()
                .chatResponse()
                // 内网模型不可达时要快速失败：云模型给足 60 秒生成长回答，
                // 内网模型 10 秒没吐第一个字就判定不可达，让前端立刻看到明确提示。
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
     * 取祖先链文本：parentId 为空走当前 head，否则从指定节点回溯到根。
     * 只保留最近 maxTurns 轮，防止长会话撑爆 token 预算。
     */
        /**
     * 用户确认查询时的引导：只做权限前置提示，不再由后端直接执行工具。
     * 模拟数据工具已移除，实时水情必须由模型调用真实工具（固定SQL / jdbc）获取，
     * 查不到就如实说明，禁止后端塞入任何假数据。
     */
    private String applyToolConfirmation(String systemPrompt, String question, String history) {
        String directive = toolConfirmDirective(question, history);
        if (directive == null) {
            return systemPrompt;
        }
        String denied = toolPermissions.denyReason(ToolPermissionRegistry.TOOL_WATER_QUERY);
        if (denied != null) {
            log.info("用户确认查询但工具权限不足：{}", denied);
            return systemPrompt + "\n\n【工具权限提示】当前账号没有实时水情查询权限。" +
                    "请用用户视角简明告知对方，并建议联系管理员开通；" +
                    "不要暴露工具名、权限码等技术细节，不要声称已经查到数据。";
        }
        return systemPrompt + "\n\n" + directive;
    }


    /**
     * 从问题或历史里提取真实水文站名（用于识别用户「需要查询」的确认追问）
     */
    private static String extractStation(String text) {
        if (text == null) {
            return null;
        }
        Matcher m = STATION_PATTERN.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    /**
     * 识别「上一轮模型问要不要调用工具，用户答需要」这种追问。
     * 单纯把「需要」塞进 history 模型会当成新问题重新走 RAG，结果答非所问；
     * 这里补一条明确指令，让模型接着上一轮的提议直接调工具。
     */
    private String toolConfirmDirective(String question, String history) {
        if (question == null || history == null || history.isBlank()) {
            return null;
        }
        String q = question.trim().replaceAll("[。！!？?，,、~\\s]", "");
        if (!q.matches("需要|要|好的|好|可以|是的|嗯|查吧|查一下|帮我查|请查|调用吧|请调用|确认")) {
            return null;
        }
        String h = history.toLowerCase();
        if (!h.contains("是否需要") && !h.contains("要不要") && !h.contains("需要我")) {
            return null;
        }
        // 模型提议的措辞不固定：可能说"查询东溪闸的设计特征值"，并未出现"工具/水情"字样。
        // 只要上下文里有已收录的站点名，就按水情查询确认处理；没有站点又没提水情则不误触发。
        String station = extractStation(history + "\n" + question);
        boolean waterContext = h.contains("工具") || h.contains("水情") || h.contains("水位")
                || h.contains("流量") || h.contains("闸") || h.contains("水库");
        if (station == null && !waterContext) {
            return null;
        }
        return "【用户已确认】用户刚刚明确表示需要查询真实水情数据。" +
                (station == null
                        ? "请优先调用固定站点的查询工具；若上文没有明确站点，请先问用户要查哪个站点。"
                        : "请优先调用固定站点的查询工具查询「" + station + "」，查不到再用 queryHydrologyData 走 jdbc 兜底。") +
                "工具没返回数据就如实说明库中暂无实测数据，禁止编造或使用模拟数据。";
    }

    /**
     * 当前用户上下文窗口偏好。
     */
    public ContextWindowVO myContextWindow() {
        return windowService.myContextWindow();
    }

    /**
     * 保存当前用户上下文窗口偏好。
     */
    public boolean saveMyContextWindow(int window) {
        return windowService.saveMyContextWindow(window);
    }

    /**
     * 按窗口大小动态取历史：预留 20% 给历史（其余给系统提示词、检索片段与回答），
     * 中文按每字符约 1.5 token 估算，从最近一轮往前累加，超预算即停止。
     * 兜底下限 1 轮，保证「继续/展开」这类简短确认仍能消解指代。
     */
    private String historyChainText(String sessionId, String parentId, int windowTokens) {
        try {
            List<TreeNode> nodes = parentId == null || parentId.isBlank()
                    ? historyStore.path(sessionId)
                    : historyStore.pathTo(sessionId, parentId);
            int budgetChars = Math.max(800, (int) (windowTokens * 0.2 / 1.5));
            int maxTurns = Math.max(1, Math.min(nodes.size() / 2, props.getHistoryMaxTurns() * 8));
            // 从最新节点往回累加字符，直到超出预算
            int from = nodes.size();
            int used = 0;
            int turns = 0;
            while (from > 0 && turns < maxTurns) {
                TreeNode n = nodes.get(from - 1);
                int cost = n.content() == null ? 0 : n.content().length();
                if (used + cost > budgetChars && turns > 0) {
                    break;
                }
                used += cost;
                from--;
                if ("user".equals(n.role())) {
                    turns++;
                }
            }
            if (from >= nodes.size()) {
                return "（无）";
            }
            StringBuilder sb = new StringBuilder();
            for (TreeNode n : nodes.subList(from, nodes.size())) {
                String content = n.content() == null ? "" : n.content();
                if (!"user".equals(n.role())) {
                    // 旧回答里若有「为null（当前无实测数据）」这类技术废话，
                    // 模型会把它们当范例照抄。历史注入前清洗掉，避免污染新回答。
                    content = content.replaceAll("[^。；\n]{0,40}为null[^。；\n]{0,40}(?:（[^）]*）)?", "");
                    content = content.replaceAll("[^。；\n]{0,40}返回值为null[^。；\n]{0,20}", "");
                    content = content.replaceAll("（当前无实测数据[^）]*）", "");
                    content = content.replaceAll("（库中暂无实测数据[^）]*）", "");
                }
                sb.append("user".equals(n.role()) ? "用户" : "助手").append("：")
                        .append(content).append('\n');
            }
            log.debug("历史上下文按窗口动态裁剪：window={} chars={}/{} turns={}", windowTokens, used, budgetChars, turns);
            return sb.length() > 0 ? sb.toString() : "（无）";
        } catch (Exception e) {
            log.warn("读取对话树上下文失败，按无历史处理", e);
            return "（无）";
        }
    }

    /**
     * 落树：user 挂到 parentId（或当前 head），assistant 再挂到 user 下。
     * 同一次问答的两条消息用父子关系绑定，rewind 到 user 即丢弃这次回答，
     * rewind 到 assistant 则完整保留——可精确控制回滚粒度。
     */
    /**
     * 落库一轮问答（问 + 答两个节点），并把节点 id 返回给调用方。
     *
     * @return {@code questionId/answerId/parentId}；调用方据此在 done 事件里回传，前端才知道刚问的这轮在哪
     */
    private Map<String, Object> appendExchange(String sessionId, String tenant, String user, String parentId, String question,
                                String answer, List<Document> hits, Map<String, Object> usage) {
        // 全程用显式 tenant+user：异步回调线程没有 ThreadLocal 身份，不能读 UserContext
        String parent = parentId == null || parentId.isBlank()
                ? historyStore.head(sessionId, tenant, user) : parentId;
        // 会话第一问时 head 还不存在：显式落成 root，别把空串回给前端——
        // 前端要拿它判断「这一轮是不是第一问」，空串会被当成"没有定位信息"。
        if (parent == null || parent.isBlank()) {
            parent = ConversationTreeStore.ROOT;
        }
        String userNode = historyStore.append(sessionId, tenant, user, parent, "user", question, null, null);
        String answerNode = historyStore.append(sessionId, tenant, user, userNode, "assistant", answer,
                retrieval.toSourceMaps(hits), null, usage);
        Map<String, Object> ids = new LinkedHashMap<>();
        ids.put("questionId", userNode);
        ids.put("answerId", answerNode);
        ids.put("parentId", parent == null ? "" : parent);
        return ids;
    }

    /**
     * 模型异常提示。
     */
    private String modelErrorMessage(String message) {
        return "【模型异常】" + message;
    }

    /**
     * 图片以 data URL 随请求传来，必须先解码成字节才能交给 Spring AI 的 Media；
     * 限制 4 张、单张 5MB 是为了避免超大 base64 撑爆请求体与模型上下文。
     */
    private List<org.springframework.ai.content.Media> imageMedia(List<String> images) {
        List<org.springframework.ai.content.Media> media = new ArrayList<>();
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
                media.add(new org.springframework.ai.content.Media(
                        org.springframework.util.MimeTypeUtils.parseMimeType(mime),
                        new org.springframework.core.io.ByteArrayResource(bytes)));
            } catch (Exception e) {
                log.warn("图片解析失败，已跳过：第 {} 张", i + 1);
            }
        }
        return media;
    }

    private ServerSentEvent<String> sse(String event, String data) {
        return ServerSentEvent.builder(data).event(event).build();
    }
}
