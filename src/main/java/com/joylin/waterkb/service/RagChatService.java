package com.joylin.waterkb.service;

import com.joylin.waterkb.security.UserContext;
import com.joylin.waterkb.vo.ContextWindowVO;

import com.joylin.waterkb.common.exception.BizException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.joylin.waterkb.common.ConversationContextResolver;
import com.joylin.waterkb.config.RagProperties;
import com.joylin.waterkb.mapper.ConversationTreeStore;
import com.joylin.waterkb.mapper.UserPreferenceStore;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.stream.Stream;
import java.util.LinkedHashSet;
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

    /**
     * 推荐问题批次池：一次生成多批，换一批时直接轮换，不再实时调模型。
     * 按用户可见范围分区（tenant+user），杜绝 A 用户生成的推荐串给 B 用户——
     * 检索本身虽按权限过滤，但池是缓存，不隔离就等于绕过权限。
     */
    private final ConcurrentHashMap<String, SuggestionPool> suggestionPools =
            new ConcurrentHashMap<>();

    private static final long POOL_TTL_MS = 30 * 60 * 1000;
    private static final long POOL_CLEANUP_INTERVAL_MS = 5 * 60 * 1000;
    private volatile long lastPoolCleanup;

    /**
     * 定期清理过期推荐池。
     */
    private void cleanSuggestionPools(long now) {
        if (now - lastPoolCleanup < POOL_CLEANUP_INTERVAL_MS) {
            return;
        }
        lastPoolCleanup = now;
        suggestionPools.entrySet().removeIf(e -> now - e.getValue().createdAt > POOL_TTL_MS);
    }

    /** 当前用户推荐池的 key：tenant+user 完全隔离（同部门不同用户也不共用） */
    private String suggestionKey() {
        UserContext.CurrentUser u = UserContext.get();
        if (u == null) {
            return "anonymous";
        }
        return (u.tenantId() == null ? "default" : u.tenantId()) + "::"
                + (u.userId() == null ? "anonymous" : u.userId());
    }

    /**
     * 推荐问题批次池，持有若干批与轮换游标
     */
    private static class SuggestionPool {
        final long createdAt;
        final List<List<String>> batches;
        final AtomicInteger cursor;

        SuggestionPool(List<List<String>> batches) {
            this.createdAt = System.currentTimeMillis();
            this.batches = batches;
            this.cursor = new AtomicInteger(0);
        }

        List<String> next() {
            if (batches.isEmpty()) {
                return List.of();
            }
            int i = Math.abs(cursor.getAndIncrement() % batches.size());
            return batches.get(i);
        }
    }

    private final VectorStore vectorStore;
    private final ModelRegistry modelRegistry;
    private final ModelConfigRepository modelConfigRepository;
    private final ConversationTreeStore historyStore;
    private final PromptTemplateLoader promptLoader;
    private final LlmCircuitBreaker breaker;
    private final RagProperties props;
    private final ObjectMapper objectMapper;
    private final UsageRecorder usageRecorder;
    private final VectorStoreAdminRepository adminRepository;
    private final UserPreferenceStore userPreferenceStore;

    private final Text2SqlTool text2SqlTool;
    private final FixedSqlToolService fixedSqlToolService;
    private final ToolPermissionRegistry toolPermissions;

    public RagChatService(VectorStore vectorStore,
                          ModelRegistry modelRegistry,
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
                          VectorStoreAdminRepository adminRepository,
                          UserPreferenceStore userPreferenceStore) {
        this.vectorStore = vectorStore;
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
        this.adminRepository = adminRepository;
        this.userPreferenceStore = userPreferenceStore;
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
        int windowTokens = resolveWindowTokens(modelId);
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
        final List<Document> hits = retrieve(retrievalQuery);

        // ===== 阶段 2：拼装知识库上下文 =====
        // "有哪些文档"是元问题：语义检索只会命中少数最相关切片，回答会漏掉大部分文件。
        // 这类问题改注入当前权限可见的完整文档清单，让模型按真实清单作答。
        String context;
        if (isDocumentListQuestion(question)) {
            context = documentListContext();
        } else {
            // 没有任何可见资料：注入硬指令，强制模型对知识库类问题拒答，禁止用自身知识编造
            context = hits.isEmpty()
                    ? "【知识库检索结果：空】当前用户可见范围内没有任何相关资料。严格按回答要求第1条：涉及具体工程/水库/站点/规程/参数/数据/业务流程的知识库类问题，一律回答「当前知识库中没有相关资料，无法回答该问题」，严禁基于通用知识或自身记忆作答。"
                    : formatContext(hits);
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
        String sourcesJson = toSourcesJson(hits);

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
            FollowUps followUps = degraded[0]
                    ? new FollowUps(answerForStore, List.of())
                    : extractFollowUps(answerForStore);
            // 无任何可见资料（拒答场景）：模型可能仍输出围绕具体主题的追问，
            // 点了还是答不出且暴露越权主题。强制换成引导性追问。
            if (hits.isEmpty() && !isDocumentListQuestion(question)) {
                followUps = new FollowUps(answerForStore, List.of());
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
                questions = fallbackFollowUps(question, hits);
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
     * 让模型基于知识库真实片段整理推荐问题：覆盖多主题、句式多样，
     * 结果缓存 30 分钟（首次调用需等模型整理，之后首页秒开）；失败返回空，由调用方回退规则生成。
     */
    public List<String> suggestQuestions(String[] seeds, int count) {
        return suggestQuestions(seeds, count, false);
    }

    public List<String> suggestQuestions(String[] seeds, int count, boolean refresh) {
        long now = System.currentTimeMillis();
        cleanSuggestionPools(now);
        String poolKey = suggestionKey();
        SuggestionPool pool = suggestionPools.get(poolKey);
        if (pool != null && now - pool.createdAt < POOL_TTL_MS && !pool.batches.isEmpty()) {
            // 换一批直接从池里轮换，零模型调用；非刷新取当前批次
            return refresh ? pool.next() : pool.batches.get(0);
        }
        try {
            StringBuilder context = new StringBuilder();
            context.append("知识库文档主题（仅列出能检索到真实内容的文档）：\n");
            // 只把「确实能检索到片段」的文档名交给模型，避免推荐出只在文档清单里、
            // 但没有可检索内容的文档（用户点进去会答"知识库中未找到相关内容"）。
            int listed = 0;
            for (Map<String, Object> d : visibleDocuments()) {
                String name = String.valueOf(d.getOrDefault("fileName", "")).trim();
                if (name.isEmpty() || "null".equals(name)) {
                    continue;
                }
                List<Document> probe = sampleChunks(name, 1);
                if (probe.isEmpty()) {
                    continue;  // 无片段：跳过
                }
                String probeName = String.valueOf(probe.get(0).getMetadata() == null ? ""
                        : probe.get(0).getMetadata().getOrDefault("fileName", ""));
                if (!probeName.isBlank() && !probeName.equals(name)) {
                    continue;  // 检索命中的是别的文档：跳过
                }
                context.append("- ").append(name.replaceAll("\\.[^.]+$", "")).append("\n");
                String text = String.valueOf(probe.get(0).getText() == null ? "" : probe.get(0).getText())
                        .replaceAll("\\s+", " ").trim();
                if (!text.isEmpty()) {
                    context.append("  内容：").append(text.length() > 120 ? text.substring(0, 120) : text).append("\n");
                }
                if (++listed >= 12 || context.length() > 2000) {
                    break;
                }
            }
            // 再附少量种子片段，覆盖不同主题
            for (int i = 0; i < Math.min(3, seeds.length); i++) {
                for (Document d : sampleChunks(seeds[i], 1)) {
                    String text = String.valueOf(d.getText() == null ? "" : d.getText()).replaceAll("\\s+", " ").trim();
                    if (text.isEmpty()) {
                        continue;
                    }
                    context.append("片段：").append(text.length() > 160 ? text.substring(0, 160) : text).append("\n");
                }
            }
            if (listed == 0 || context.length() < 40) {
                return List.of();
            }

            // 推荐是辅助能力，用稳定可用的云端 CHAT；内网模型常不可达，别让它拖慢首页
            ModelConfig c = modelConfigRepository.findAll().stream()
                    .filter(m -> "CHAT".equalsIgnoreCase(m.getType()) && m.isEnabled()
                            && m.getBaseUrl() != null && m.getBaseUrl().contains("dashscope"))
                    .findFirst().orElse(modelConfigRepository.findActive("CHAT"));
            if (c == null) {
                return List.of();
            }
            ChatClient client = modelRegistry.chatClientFor(c);
            // 一次生成 4 批，换一批时直接轮换，避免每次点都等模型
            int generateCount = Math.max(8, count * 4);
            String prompt = "你是水利知识库的引导助手。下面是知识库真实文档的主题和片段。\n"
                    + "请提出 " + generateCount + " 个用户最可能关心的、面向文档整体内容的问题，帮助用户了解这个知识库能回答什么。\n"
                    + "严格要求：\n"
                    + "1. 只能针对上面「列出了内容」的文档提问题，禁止提及没有给出内容的文档名；不要引用片段里的具体数字、行号、小节号或半截句子；\n"
                    + "2. 覆盖不同主题，问法多样（是什么/有哪些要求/怎么操作/什么条件下/为什么）；\n"
                    + "3. 每个问题 10-30 个字，通顺完整，以中文问号结尾；\n"
                    + "4. 只输出问题本身，每行一个，不要编号、不要解释。\n\n"
                    + context.toString();
            // 首页推荐是同步接口：模型熔断打开时直接返回空（controller 有规则兜底），
            // 避免模型抖动期间每个首页请求都去撞 60s 读超时 × 3 次重试，打满 Tomcat 线程池。
            if (!breaker.allowCall()) {
                return List.of();
            }
            String raw;
            try {
                raw = client.prompt().system("你是问题生成助手，只输出问题列表。").user(prompt).call().content();
                breaker.recordSuccess();
            } catch (Exception e) {
                breaker.recordFailure();
                log.warn("推荐问题生成失败，本轮走规则兜底：{}", e.getMessage());
                return List.of();
            }
            List<String> out = new ArrayList<>();
            if (raw != null) {
                for (String line : raw.split("\\r?\\n")) {
                    String q = line.replaceAll("^\\s*\\d+[.、)]\\s*", "").replaceAll("^[-*•]\\s*", "")
                            .replaceAll("[?？\\s]+$", "").trim();
                    if (q.length() >= 8 && q.length() <= 40 && !out.contains(q + "？")) {
                        out.add(q + "？");
                    }
                    if (out.size() >= generateCount) {
                        break;
                    }
                }
            }
            if (out.isEmpty()) {
                return List.of();
            }
            // 拆成若干批，每批 count 条；不足一批时用现有问题补齐避免空白
            List<List<String>> batches = new ArrayList<>();
            for (int i = 0; i < out.size(); i += count) {
                batches.add(List.copyOf(out.subList(i, Math.min(i + count, out.size()))));
            }
            SuggestionPool fresh = new SuggestionPool(batches);
            suggestionPools.put(poolKey, fresh);
            // 首次已经消费了第 0 批，游标后移一位，避免下次刷新拿到同一批
            fresh.cursor.incrementAndGet();
            return batches.get(0);
        } catch (Exception e) {
            log.warn("模型整理推荐问题失败，回退规则生成：{}", e.getMessage());
            return List.of();
        }
    }

    /**
     * 按任意查询取真实片段（推荐问题用；复用同一套向量检索与权限过滤）
     */
    public List<Document> sampleChunks(String query, int topK) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        try {
            List<Document> result = vectorStore.similaritySearch(SearchRequest.builder()
                    .query(query).topK(topK).similarityThreshold(0.0).build());
            return result == null ? List.of() : result;
        } catch (Exception e) {
            log.warn("推荐问题取片段失败：{}", e.getMessage());
            return List.of();
        }
    }

    /**
     * 当前账号可见的知识库文档（推荐问题用；沿用文档列表的租户/行级权限过滤）
     */
    public List<Map<String, Object>> visibleDocuments() {
        List<Map<String, Object>> docs = adminRepository.listDocuments();
        return docs == null ? List.of() : docs;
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
     * 构建模型输出的 token 流。模型构建失败也降级为检索原文，不让问答接口 500。
     * 独立成方法避免 try/catch 里 chatClient 的编译期确定赋值歧义。
     * 用 chatResponse() 而非 content()：流式响应的 usage 元数据挂在最后一个
     * ChatResponse 上，只有完整对象流才能拿到输入/输出 Token 用于用量统计。
     */
    /** 内网模型（非 DashScope 云服务）连通性差，用更短的超时快速失败 */
    private static boolean isInternalModel(ModelConfig c) {
        if (c == null || c.getBaseUrl() == null) {
            return false;
        }
        String url = c.getBaseUrl().toLowerCase();
        return !url.contains("dashscope") && !url.contains("openai.com");
    }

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
     * 取本次对话生效的上下文窗口：优先当前用户的个人偏好（必须在模型可选档位内），
     * 未设置或越界则回落模型配置，再兜底 128K。用户偏好是 per-user 的，不影响其他用户。
     */
    private int resolveWindowTokens(Long modelId) {
        // 先解析模型的可选档位（用户偏好必须是档位之一，防止绕过 UI 写入任意值）
        List<Integer> allowed = List.of();
        int modelWindow = UserPreferenceStore.DEFAULT_CONTEXT_WINDOW;
        try {
            ModelConfig c = modelId == null ? modelConfigRepository.findActive("CHAT") : modelConfigRepository.findById(modelId);
            if (c != null) {
                if (c.getContextWindow() != null && c.getContextWindow() > 0) {
                    modelWindow = c.getContextWindow();
                }
                allowed = parseWindowOptions(c.getContextWindows());
            }
        } catch (Exception ignored) { /* 取不到就按默认窗口 */ }
        // 用户个人偏好：命中档位才生效（档位为空时只要 >0 即可）
        try {
            Integer pref = userPreferenceStore.getContextWindowForCurrentUser();
            if (pref != null && pref > 0 && (allowed.isEmpty() || allowed.contains(pref))) {
                return pref;
            }
        } catch (Exception ignored) { /* 偏好读取失败不影响主流程 */ }
        // 未设置偏好一律用标准 128K，不跟随模型配置值（模型配置只提供可选档位）
        return UserPreferenceStore.DEFAULT_CONTEXT_WINDOW;
    }

    /**
     * 取当前用户上下文窗口偏好及可选档位，供问答页悬浮卡片展示。
     *
     * @return 窗口偏好出参
     */
    public ContextWindowVO myContextWindow() {
        List<Integer> allowed = List.of();
        try {
            ModelConfig c = modelConfigRepository.findActive("CHAT");
            if (c != null) {
                allowed = parseWindowOptions(c.getContextWindows());
            }
        } catch (Exception ignored) { /* 取不到档位就用标准档位 */ }
        if (allowed.isEmpty()) {
            allowed = List.of(32000, 64000, 128000, 256000, 512000, 960000);
        }
        // 用户未设置偏好一律标准 128K，不跟随模型配置值
        Integer pref = userPreferenceStore.getContextWindowForCurrentUser();
        boolean hasPref = pref != null && pref > 0 && allowed.contains(pref);
        return new ContextWindowVO(
                hasPref ? pref : UserPreferenceStore.DEFAULT_CONTEXT_WINDOW, allowed, !hasPref);
    }

    /**
     * 保存当前用户的上下文窗口偏好。只接受模型可选档位内的值。
     *
     * @param window 窗口 tokens
     * @return 是否保存成功（false 表示不在可选档位内）
     */
    public boolean saveMyContextWindow(int window) {
        List<Integer> allowed = myContextWindow().contextWindows();
        if (!allowed.contains(window)) {
            return false;
        }
        userPreferenceStore.saveContextWindowForCurrentUser(window);
        return true;
    }

    /** 解析模型可选窗口档位 JSON 数组（如 "[128000,256000]"）；解析失败返回空列表 */
    private List<Integer> parseWindowOptions(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            com.fasterxml.jackson.databind.JsonNode node = objectMapper.readTree(json);
            if (!node.isArray()) {
                return List.of();
            }
            List<Integer> out = new ArrayList<>();
            node.forEach(n -> { if (n.canConvertToInt()) out.add(n.intValue()); });
            return out;
        } catch (Exception e) {
            return List.of();
        }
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
                toSourceMaps(hits), null, usage);
        Map<String, Object> ids = new LinkedHashMap<>();
        ids.put("questionId", userNode);
        ids.put("answerId", answerNode);
        ids.put("parentId", parent == null ? "" : parent);
        return ids;
    }

    /**
     * 把检索命中转成可存入节点 JSON 的来源片段（回显引用卡片用）
     */
    private List<Map<String, Object>> toSourceMaps(List<Document> hits) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Document d : hits) {
            out.add(Map.of(
                    "fileName", String.valueOf(d.getMetadata().getOrDefault("fileName", "")),
                    "chunkIndex", String.valueOf(d.getMetadata().getOrDefault("chunkIndex", "")),
                    "preview", preview(d.getText(), 80)));
        }
        return out;
    }

    /**
     * 执行向量检索，异常时返回空列表（降级为无上下文模式）。
     * 单独抽方法保证返回值单次赋值，可在后续 lambda 中安全引用。
     */
    private List<Document> retrieve(String question) {
        try {
            List<Document> result = vectorStore.similaritySearch(SearchRequest.builder()
                    .query(question)
                    .topK(props.getTopK())
                    .similarityThreshold(props.getSimilarityThreshold())
                    .build());
            return result == null ? List.of() : result;
        } catch (Exception e) {
            log.error("向量检索失败，本次回答将不带知识库上下文", e);
            return List.of();
        }
    }

    /**
     * "有哪些文档"这类元问题：走真实文档清单，不走语义检索
     */
    private boolean isDocumentListQuestion(String question) {
        String q = String.valueOf(question == null ? "" : question).replaceAll("\\s", "");
        return q.matches(".*(哪些文档|什么文档|文档有哪些|文档清单|可检索.{0,6}文档|能检索.{0,6}文档|知识库.{0,6}文档).*");
    }

    /**
     * 当前账号可见的全部文档名，按文档清单接口的同一份权限口径生成
     */
    private String documentListContext() {
        try {
            List<Map<String, Object>> docs = adminRepository.listDocuments();
            List<String> names = new ArrayList<>();
            if (docs != null) {
                for (Map<String, Object> d : docs) {
                    String name = String.valueOf(d.getOrDefault("fileName", ""));
                    if (!name.isEmpty() && !"null".equals(name)) {
                        names.add(name);
                    }
                }
            }
            if (names.isEmpty()) {
                return "【知识库文档清单】当前没有可见文档。";
            }
            // 这是「与本次问题相关的文档清单」，不是知识库全量（全量可能几十份，塞进 Prompt 会爆上下文）。
            // 之前写成「当前知识库中包含以下文档（共N份）」，用户按 N 和知识库总数对不上，以为数据错了。
            StringBuilder sb = new StringBuilder("【与本次问题相关的知识库文档（共 ").append(names.size()).append(" 份，按文件名列出）】\n");
            for (int i = 0; i < names.size(); i++) {
                sb.append(i + 1).append(". ").append(names.get(i)).append('\n');
            }
            return sb.toString();
        } catch (Exception e) {
            log.warn("文档清单上下文生成失败：{}", e.getMessage());
            return "（知识库文档清单暂时无法获取）";
        }
    }

    /**
     * 把检索片段拼成 Prompt 上下文，每段带来源文件名（提示模型可溯源）。
     */
    private String formatContext(List<Document> hits) {
        StringBuilder sb = new StringBuilder();
        int i = 1;
        for (Document d : hits) {
            Map<String, Object> meta = d.getMetadata();
            sb.append("【片段").append(i++).append("｜来源：")
                    .append(meta.getOrDefault("fileName", "未知文件")).append("】\n")
                    .append(d.getText()).append("\n\n");
        }
        return sb.toString();
    }

    /**
     * 模型不可用时的明确错误提示：不再把检索原文包装成回答
     */
    private String modelErrorMessage(String message) {
        return "【模型异常】" + message;
    }


    /**
     * 引用片段序列化为 JSON（sources 事件载荷）。
     */
    private String toSourcesJson(List<Document> hits) {
        try {
            List<Map<String, Object>> list = new ArrayList<>();
            for (Document d : hits) {
                list.add(Map.of(
                        "fileName", String.valueOf(d.getMetadata().getOrDefault("fileName", "")),
                        "chunkIndex", String.valueOf(d.getMetadata().getOrDefault("chunkIndex", "")),
                        "preview", preview(d.getText(), 80)));
            }
            return objectMapper.writeValueAsString(list);
        } catch (Exception e) {
            return "[]";
        }
    }

    private String preview(String text, int max) {
        String t = text.replace("\n", " ").trim();
        return t.length() > max ? t.substring(0, max) + "…" : t;
    }

    /**
     * 从回答正文里剥离模型按 prompt 约定输出的「推荐追问」标记块。
     * 不靠正则猜正文问句（"是否现在开始？"这类确认句会被误判），只认专用标记，准确率确定。
     */
    /**
     * 模型偶尔输出空的推荐追问块，前端就没有可点的问题；用本轮检索到的文档主题
     * 生成兜底追问，保证回答末尾总有下一步引导。
     */
    private List<String> fallbackFollowUps(String question, List<Document> hits) {
        List<String> out = new ArrayList<>();
        if (hits != null) {
            LinkedHashSet<String> docs = new LinkedHashSet<>();
            for (Document d : hits) {
                Object name = d.getMetadata() == null ? null : d.getMetadata().get("fileName");
                if (name != null && !String.valueOf(name).isBlank()) {
                    String n = String.valueOf(name).replaceAll("\\.[^.]+$", "");
                    if (n.length() <= 30) {
                        docs.add(n);
                    }
                }
                if (docs.size() >= 2) {
                    break;
                }
            }
            int i = 0;
            for (String doc : docs) {
                out.add("「" + doc + "」中有哪些关键要求？");
                if (++i >= 2) {
                    break;
                }
            }
        }
        if (out.isEmpty() && question != null && !question.isBlank()) {
            // 没有任何可见资料（拒答场景）：不能围绕用户问题硬造追问，
            // 否则「关于XX还有哪些注意事项」点了还是答不出，且暴露了越权主题。
            // 只给能真正解决的引导性问题。
            out.add("如何上传相关资料到知识库？");
            out.add("如何确认我对知识库的访问权限？");
        }
        return out;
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

    private FollowUps extractFollowUps(String answer) {
        if (answer == null || !answer.contains(FOLLOWUP_BEGIN)) {
            return new FollowUps(answer == null ? "" : answer, List.of());
        }
        int begin = answer.lastIndexOf(FOLLOWUP_BEGIN);
        int end = answer.indexOf(FOLLOWUP_END, begin + FOLLOWUP_BEGIN.length());
        if (end < 0) {
            return new FollowUps(answer, List.of());
        }
        String body = (answer.substring(0, begin) + answer.substring(end + FOLLOWUP_END.length())).trim();
        String block = answer.substring(begin + FOLLOWUP_BEGIN.length(), end);
        List<String> questions = new ArrayList<>();
        for (String line : block.split("\\R")) {
            String q = stripBullet(line.trim());
            if (q.isEmpty()) {
                continue;
            }
            if (!q.endsWith("？") && !q.endsWith("?")) {
                q = q + "？";
            }
            if (q.length() <= 60) {
                questions.add(q);
            }
            if (questions.size() >= 3) {
                break;
            }
        }
        return new FollowUps(body, questions);
    }

    private String stripBullet(String line) {
        return line.replaceFirst("^[-–—•*·\\d一二三四五六七八九十、.\\s]+", "").trim();
    }

    private record FollowUps(String body, List<String> questions) {}
    private static final String FOLLOWUP_BEGIN = "【推荐追问】";
    private static final String FOLLOWUP_END = "【推荐追问结束】";

    private ServerSentEvent<String> sse(String event, String data) {
        return ServerSentEvent.builder(data).event(event).build();
    }
}
