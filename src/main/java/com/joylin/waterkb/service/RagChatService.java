package com.joylin.waterkb.service;

import com.joylin.waterkb.security.UserContext;
import com.joylin.waterkb.vo.ContextWindowVO;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.joylin.waterkb.common.CitationMatcher;
import com.joylin.waterkb.common.ConversationContextResolver;
import com.joylin.waterkb.common.MetricsRecorder;
import com.joylin.waterkb.mapper.DocumentSummaryRow;
import com.joylin.waterkb.config.RagProperties;

import com.joylin.waterkb.model.ModelConfig;
import com.joylin.waterkb.model.TreeNode;
import com.joylin.waterkb.service.ModelRegistry;
import com.joylin.waterkb.service.LlmCircuitBreaker;
import com.joylin.waterkb.mapper.UsageRecorder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.document.Document;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import java.util.concurrent.TimeoutException;

/**
 * RAG 问答核心服务：检索 → 拼装 Prompt → 流式生成（含熔断降级）。
 */
@Service
public class RagChatService {

    private static final Logger log = LoggerFactory.getLogger(RagChatService.class);

    private final ChatSuggestionService suggestionService;
    private final ChatPromptBuilder promptBuilder;
    private final ModelRegistry modelRegistry;
    private final ChatUsageService usageService;
    private final PromptTemplateLoader promptLoader;
    private final LlmCircuitBreaker breaker;
    private final RagProperties props;
    private final ObjectMapper objectMapper;
    private final UsageRecorder usageRecorder;
    private final ChatRetrievalService retrieval;
    private final ChatWindowService windowService;
    private final ConversationSummaryService summaryService;

    private final ChatStreamAssembler assembler;
    private final MetricsRecorder metrics;
    private final UserMemoryService userMemoryService;

    public RagChatService(ModelRegistry modelRegistry,
                          ChatPromptBuilder promptBuilder,
                          ChatUsageService usageService,
                          PromptTemplateLoader promptLoader,
                          LlmCircuitBreaker breaker,
                          RagProperties props,
                          ObjectMapper objectMapper,
                          UsageRecorder usageRecorder,
                          ChatRetrievalService retrieval,
                          ChatWindowService windowService,
                          ConversationSummaryService summaryService,
                          ChatSuggestionService suggestionService,
                          ChatStreamAssembler assembler, MetricsRecorder metrics,
                          UserMemoryService userMemoryService) {
        this.metrics = metrics;
        this.userMemoryService = userMemoryService;
        this.suggestionService = suggestionService;
        this.promptBuilder = promptBuilder;
        this.modelRegistry = modelRegistry;
        this.usageService = usageService;
        this.assembler = assembler;
        this.promptLoader = promptLoader;
        this.breaker = breaker;
        this.props = props;
        this.objectMapper = objectMapper;
        this.usageRecorder = usageRecorder;
        this.retrieval = retrieval;
        this.windowService = windowService;
        this.summaryService = summaryService;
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
        return chatStream(sessionId, question, parentId, modelId, images, null, null);
    }

    /**
     * RAG 问答主链路（带本轮图片文件名与输入框原文）。
     *
     * @param images          本轮图片的 data URL，仅送多模态模型，不落库
     * @param imageNames      本轮图片的文件名（按图片在输入框中的先后顺序），随提问落库，
     *                        供刷新后历史恢复精确定位附件、聊天框显示与输入框一致的文件名
     * @param displayQuestion 输入框原样内容（含图片位置占位符 \uE000），只用于落库还原图片位置，
     *                        不参与检索与提示词；为空时退回 question
     */
    public Flux<ServerSentEvent<String>> chatStream(String sessionId, String question, String parentId, Long modelId,
                                                    List<String> images, List<String> imageNames,
                                                    String displayQuestion) {
        // 压缩提示必须早于压缩动作发出：LLM 摘要可能耗时数秒，
        // 若等同步方法体算完历史才返回 Flux，用户会看到几秒无任何响应。
        // 这里用 defer 把"判断+发提示"放到订阅时，concat 完再执行真正的问答链路。
        return Flux.defer(() -> {
            int windowTokens = windowService.resolveWindowTokens(modelId);
            // 精确判断：只有"要调大模型摘要"才提示。本地折叠是毫秒级的，静默处理，
            // 否则每轮都弹提示、用户还以为卡住了（早期版本就是这个毛病）。
            List<TreeNode> target = promptBuilder.compressionTarget(sessionId, parentId, windowTokens);
            boolean need = !target.isEmpty() && summaryService.needsModelSummary(
                    target, sessionId, target.get(target.size() - 1).id());
            Flux<ServerSentEvent<String>> hint = need
                    ? Flux.just(sse("compacting", "{\"message\":\"正在压缩历史上下文，请稍候…\"}"))
                    : Flux.empty();
            return hint.concatWith(Flux.defer(() ->
                    chatStreamCore(sessionId, question, parentId, modelId, images, imageNames, displayQuestion)));
        });
    }

    /**
     * 真正的问答链路（原 chatStream 方法体）。
     */
    private Flux<ServerSentEvent<String>> chatStreamCore(String sessionId, String question, String parentId, Long modelId,
                                                         List<String> images, List<String> imageNames,
                                                         String displayQuestion) {
        // 落库用的提问文本：带占位符的原文优先（前端刷新后才能把图片还原到原位置），
        // 但空白的原文（纯图提问没有文字）也允许，此时 content 就是若干占位符。
        final String contentForStore = displayQuestion == null || displayQuestion.isBlank()
                ? question : displayQuestion;
        // 同步捕获身份快照：SSE 的 doFinally 在 Reactor 异步线程执行，
        // 那时 Filter 已 clear ThreadLocal，直接读会拿到 anonymous/default（多租户串台）。
        metrics.chatRequest();
        final String tenantAtStart = UserContext.get().tenantId();
        final String userAtStart = UserContext.get().userId();
        final long startAt = System.currentTimeMillis();
        final AtomicReference<Usage> usageRef = new AtomicReference<>();
        // 本轮上下文各部分的字符数，done 时按模型真实 promptTokens 占比拆成 token 分解
        final AtomicReference<int[]> ctxCharsRef = new AtomicReference<>(new int[5]);
        // 本轮是否调用了真实数据工具：用了工具就等于答案来自数据库，不该再显示知识库引用片段
        final AtomicReference<Boolean> usedToolRef = new AtomicReference<>(Boolean.FALSE);
        // 本轮是否通过 save_memory 工具写入了记忆：done 事件带回，前端据此刷新记忆列表
        final AtomicReference<String> memorySavedRef = new AtomicReference<>();

        // ===== 阶段 0：先取历史，用于消解「需要/继续/展开」这类简短确认 =====
        // 用户答「需要」时若直接拿这两个字去检索，知识库必然检索不到，模型便答非所问。
        // 必须先用上一轮的核心议题改写检索词，并把「用户在确认上一轮提议」注入 prompt。
        // 历史轮数按所选模型的上下文窗口动态算：窗口越大带的历史越多，
        // 不再用固定的 history-max-turns（32K 和 256K 带一样多是浪费）。
        int windowTokens = windowService.resolveWindowTokens(modelId);
        ChatPromptBuilder.HistoryChain chain = promptBuilder.historyChain(sessionId, parentId, windowTokens);
        String history = chain.text();
        // 本轮压缩信息：done 事件带回，前端据此更新提示（压缩了几条、是否只做了本地折叠）
        final int compressedCount = chain.compressed();
        final boolean compressedLocal = chain.localOnly();
        // 是否需要借助上一轮上下文：判据是信息量（长度）与句法形式（疑问词开头），
        // 不枚举「需要/继续/展开」等同义词——换个说法就失效，且永远补不全。
        boolean needsCtx = ConversationContextResolver.needsContext(question);
        // 上一轮回答引用过的文档：追问时用它做检索主题并收窄结果范围
        final List<String> lastFiles = needsCtx
                ? promptBuilder.lastCitedFiles(sessionId, parentId)
                : List.of();
        String retrievalQuery;
        if (needsCtx) {
            String topic = lastFiles.isEmpty()
                    ? ConversationContextResolver.lastUserTopic(history)
                    : stripExtension(lastFiles.get(0));
            if (topic != null && !topic.isBlank() && !topic.contains(question)) {
                // 文档名是知识库里最强的定位特征：「语音服务调用接口文档 怎么对接」能锁定该文件；
                // 而整句拼接会把「有什么接口」「对接」这类通用词带进来，反而召回一堆讲对接的无关文档。
                retrievalQuery = topic + " " + question;
            } else {
                retrievalQuery = ConversationContextResolver.rewriteQuery(question, history);
            }
        } else {
            retrievalQuery = question;
        }
        if (!retrievalQuery.equals(question)) {
            // 用户问题属业务敏感内容：只记长度，不记原文（排障可用 requestId 关联审计）
            log.warn("[followup] 检索词补全：原问题{}字 → 检索词{}字，锁定文档{}份",
                    question.length(), retrievalQuery.length(), lastFiles.size());
        }

        // ===== 阶段 1：相似度检索 =====
        // ES 混合检索内部会先把问题交给 EmbeddingModel 向量化，再跑 BM25+kNN+RRF
        // 检索失败不阻塞问答：降级为"无资料"模式，按 prompt 第1条对知识库类问题明确拒答，
        // 绝不让模型仅凭自身知识作答（有权限隔离，无权限用户看到内容=越权泄露）
        // 召回用带主题词的 query 保证不漏，判分用「上一轮完整问题 + 当前问题」保证不错；
        // 相关性由重排模型逐条打分决定，不再按文件名硬性收窄（别的文档真有相关内容时同样能命中）
        String lastQuestion = ConversationContextResolver.lastUserTopic(history);
        String rerankQuery = needsCtx && lastQuestion != null && !lastQuestion.isBlank()
                ? lastQuestion + " " + question
                : retrievalQuery;
        // 列举型问题（「有哪些接口」「分别是什么」）需要宽召回：
        // 每个片段只讲一个接口，严格重排会把它们全部判为回答不全而丢弃
        final boolean enumerate = ConversationContextResolver.isEnumerationQuestion(question);
        final List<Document> hits = retrieval.retrieve(retrievalQuery, rerankQuery, enumerate);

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
        systemPrompt = promptBuilder.applyToolConfirmation(systemPrompt, question, history);
        // 注入当前用户跨会话记住的个人规则。此时 Controller 已在 boundedElastic 线程里
        // resumeForAsync 还原真实身份，service 内部按 ThreadLocal 的用户+租户查询即可。
        // 片段里已声明「优先级低于系统安全规则」，防止用户用记忆覆盖防越权/防编造约束。
        String memoryFragment = userMemoryService.promptFragment();
        if (memoryFragment != null && !memoryFragment.isEmpty()) {
            systemPrompt += memoryFragment;
        }
        // 需要借助上文的问题（确认、省略主语的追问）：补一条通用指令，
        // 让模型接着上一轮议题回答，而不是把它当成独立的新问题重新检索。
        if (needsCtx && !retrievalQuery.equals(question)) {
            String topic = ConversationContextResolver.lastUserTopic(history);
            systemPrompt += "\n\n【多轮追问】用户当前问题「" + question + "」省略了主语，承接的是上一轮议题"
                    + (topic == null ? "" : "「" + topic + "」") + "。"
                    + "必须沿用【历史对话】与上方片段中的同一主题继续作答，"
                    + "不要切换到其他文档、其他系统或其他业务领域；"
                    + "检索片段若与上文主题无关，宁可忽略片段也不要据此改变话题。";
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
            String fallback = assembler.modelErrorMessage("所有对话模型暂时不可用，请检查模型配置或稍后重试");
            answerBuf.append(fallback);
            tokens = Flux.just(fallback);
        } else {
            // 每次调用动态取当前激活的 Chat 模型（含 Tool Calling 工具注册）
            tokens = assembler.buildTokens(question, systemPrompt, answerBuf, degraded, hits, usageRef,
                    ctxCharsRef, usedToolRef, modelId, healthy, images, memorySavedRef);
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
                String model = usageService.activeChatModelName(modelId);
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
                nodes = usageService.appendExchange(sessionId, tenantAtStart, userAtStart, parentId, contentForStore,
                        answerForStore, sourcesToSave, usage, imageNames);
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
            // 引用归因：前置 sources 是全部候选，这里只回传回答真正用到的片段，
            // 前端以 done.sources 覆盖展示，避免「引用了一堆没用到的资料」
            if (!degraded[0] && !hits.isEmpty()) {
                // 优先按模型标注的 [N] 取片段；模型没标时退回内容重合度反推
                List<Document> cited = CitationMatcher.resolve(hits, answerForStore);
                if (cited.size() < hits.size()) {
                    done.put("sources", retrieval.toSourceMaps(cited));
                    log.info("[citation] 引用归因：候选{}段 → 实际引用{}段", hits.size(), cited.size());
                }
            }
            if (degraded[0]) {
                metrics.chatDegraded();
                // 熔断/降级分支没有真实请求模型，不记用量、也不回消耗值
                // （回 0 会让用户误以为这次调用免费，属于数据失真）
                done.put("degraded", true);
            } else if (usage != null) {
                done.put("usage", usage);
            }
            // 本轮通过 save_memory 工具真正写入了记忆：带回提示文案，前端据此刷新列表并轻提示
            String memorySaved = memorySavedRef.get();
            if (memorySaved != null) {
                done.put("memorySaved", memorySaved);
            }
            // 本轮压缩了历史：带回条数与方式，前端把"正在压缩"提示更新为完成文案
            if (compressedCount > 0) {
                done.put("contextCompressed", compressedCount);
                done.put("contextCompressedLocal", compressedLocal);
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
                        if (failed != null && ChatStreamAssembler.isInternalModel(failed)) {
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
                            usageService.appendExchange(sessionId, tenantAtStart, userAtStart, parentId, contentForStore, text, List.of(), null, imageNames);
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
                        usageService.appendExchange(sessionId, tenantAtStart, userAtStart, parentId, contentForStore, text, hits, null, imageNames);
                    } catch (Exception e) {
                        log.warn("停止生成后的部分落库失败：{}", e.getMessage());
                    }
                });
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
    public List<DocumentSummaryRow> visibleDocuments() {
        return retrieval.visibleDocuments();
    }

    /**
     * 当前用户上下文窗口偏好。
     */
    public ContextWindowVO myContextWindow(Long modelId) {
        return windowService.myContextWindow(modelId);
    }

    /**
     * 保存当前用户在指定模型下的上下文窗口偏好。
     */
    public boolean saveMyContextWindow(Long modelId, int window) {
        return windowService.saveMyContextWindow(modelId, window);
    }

    /**
     * 去掉目录与扩展名，只留文档主名（检索时主名比全名更稳）。
     */
    private static String stripExtension(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return null;
        }
        String name = fileName;
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    /**
     * 追问时把检索结果收窄到上一轮引用的文档。
     * 只有确实命中时才收窄：一份都没命中就保留全量，避免因为文档被删/改名而答不出。
     */
    private ServerSentEvent<String> sse(String event, String data) {
        return ServerSentEvent.builder(data).event(event).build();
    }
}
