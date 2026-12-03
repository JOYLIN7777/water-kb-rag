package com.joylin.waterkb.controller;

import com.joylin.waterkb.common.exception.BizException;
import com.joylin.waterkb.dto.chat.ChatSessionCreateDTO;
import com.joylin.waterkb.dto.chat.ChatSessionUpdateDTO;
import com.joylin.waterkb.mapper.ChatSessionStore;
import com.joylin.waterkb.mapper.ConversationTreeStore;
import com.joylin.waterkb.service.RagChatService;
import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.security.RequirePermission;
import com.joylin.waterkb.service.ToolPermissionRegistry;
import com.joylin.waterkb.dto.ChatRequest;
import com.joylin.waterkb.dto.ContextWindowUpdateDTO;
import com.joylin.waterkb.vo.ContextWindowVO;
import com.joylin.waterkb.vo.ChatSessionActionVO;
import com.joylin.waterkb.vo.chat.ChatVO.ContextBreakdownVO;
import com.joylin.waterkb.vo.chat.ChatVO.HistoryMessageVO;
import com.joylin.waterkb.vo.chat.ChatVO.ModelVO;
import com.joylin.waterkb.vo.chat.ChatVO.SessionItemVO;
import com.joylin.waterkb.vo.chat.ChatVO.SourceVO;
import com.joylin.waterkb.vo.chat.ChatVO.ToolVO;
import com.joylin.waterkb.vo.chat.ChatVO.UsageVO;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.joylin.waterkb.mapper.ModelConfigRepository;
import com.joylin.waterkb.model.ModelConfig;
import com.joylin.waterkb.security.UserContext;
import org.springframework.ai.document.Document;
import reactor.core.scheduler.Schedulers;

/**
 * 问答与工具接口。
 */
@RestController
@RequestMapping("/api/chat")
@RequirePermission(Permission.CHAT_USE)
public class ChatController {

    private final RagChatService ragChatService;
    private final ConversationTreeStore treeStore;
    private final ChatSessionStore sessionStore;
    private final ToolPermissionRegistry toolPermissions;
    private final ModelConfigRepository models;

    public ChatController(RagChatService ragChatService,
                          ConversationTreeStore treeStore,
                          ChatSessionStore sessionStore,
                          ToolPermissionRegistry toolPermissions,
                          ModelConfigRepository models) {
        this.ragChatService = ragChatService;
        this.treeStore = treeStore;
        this.sessionStore = sessionStore;
        this.toolPermissions = toolPermissions;
        this.models = models;
    }

    /**
     * RAG 问答（SSE 流式）。
     * parentId 为空则顺着当前 head 继续；传历史节点 ID 则从该点分叉。
     * 事件流：sources（引用片段）→ message（增量文本）→ done（结束）。
     */
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> chat(@RequestBody @Valid ChatRequest req) {
        // 请求线程先捕获身份快照：subscribeOn 会把后续计算移到 boundedElastic 线程，
        // 那里没有 Filter 的 ThreadLocal，不带上就会变成 anonymous（多租户串台）。
        final UserContext.CurrentUser principal = UserContext.get();
        // 全部 CHAT 模型被禁用时明确告诉用户，而不是让它变成一次「连接中断」网络错误
        return Flux.defer(() -> {
            // boundedElastic 线程恢复身份；流结束统一清理，避免线程复用串给下一个请求
            UserContext.CURRENT_TEST(principal);
            ModelConfig chosen = req.modelId() == null
                    ? models.findActive("CHAT") : models.findById(req.modelId());
            if (chosen == null || !"CHAT".equalsIgnoreCase(chosen.getType()) || !chosen.isEnabled()) {
                return Flux.just(ServerSentEvent.<String>builder().event("error")
                        .data("所选对话模型不可用（已禁用或未激活），请联系管理员在「模型设置」中启用。")
                        .build());
            }
            return ragChatService.chatStream(req.sessionId(), req.question(), req.parentId(), req.modelId(), req.images());
        }).doFinally(sig -> UserContext.clear())
          .subscribeOn(Schedulers.boundedElastic());
        // subscribeOn：把前置检索（Embedding+ES+查库）offload 到 boundedElastic，
        // 避免 SSE 订阅时这些同步重活占住 Tomcat 请求线程；身份快照在 chatStream 开头
        // 同步捕获（那时还在请求线程的子任务里，ThreadLocal 可见），不会被这里影响。
    }

    /**
     * 首页推荐问题：从当前账号最近的提问里去重整理，不是写死的示例。
     * 没历史时返回空列表，由前端回退到默认引导语。
     */
    /**
     * 显式校验会话归属：sessionId 必须属于当前账号，避免只靠 Redis key 隐式隔离
     */
    private void assertOwned(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) throw BizException.badRequest("sessionId 不能为空");
        if (!sessionStore.exists(sessionId)) throw BizException.notFound("会话不存在或不属于当前账号");
    }

    /**

     * 推荐问题的切入词：覆盖知识库常见主题，按时间轮换，避免每次都是那几条

     */
    private static final String[] SUGGEST_SEEDS = {
            "水库调度 汛限水位 防洪限制", "监测设备 布设 运维 预警", "闸门 启闭 操作规程 流量",
            "应急预案 响应 分级 处置", "水质 水生态 监测 评价", "工程 除险加固 设计 标准",
            "巡视检查 安全监测 巡检路线", "降雨 洪水 预报 调度方案"
    };

    /**

     * 从片段真实内容里提炼一个短主题，再套多样问法，避免千篇一律的「主要包含哪些内容」

     */
    private String questionFromChunk(String text, int variant) {
        String t = String.valueOf(text == null ? "" : text)
                .replaceAll("【片段[^】]*】", " ").replaceAll("\\s+", " ").trim();
        if (t.length() < 12) return "";
        // 取一个完整分句；全是数字/符号的片段（表格、参数行）直接丢弃
        String[] parts = t.split("(?<=[。；！？])");
        String clause = parts.length > 0 ? parts[0].trim() : t;
        clause = clause.replaceAll("^[0-9一二三四五六七八九十、.．\\s]+", "").trim();
        if (clause.length() > 34 || clause.replaceAll("[^\\u4e00-\\u9fa5]", "").length() < 8) return "";
        if (clause.length() < 6) return "";
        // 去掉句尾标点，按主题词长度择问法
        String core = clause.replaceAll("[。；！？,，、]$", "");
        String[] templates = {
                "关于「%s」，具体是怎么规定的？",
                "%s，需要满足哪些要求？",
                "实际工作中如何处理「%s」？",
                "「%s」涉及哪些关键要点？",
                "%s的依据是什么？"
        };
        return String.format(templates[variant % templates.length], core);
    }

    @GetMapping("/suggestions")
    public List<String> suggestions(@RequestParam(required = false, defaultValue = "4") int limit,
                                    @RequestParam(required = false, defaultValue = "false") boolean refresh) {
        // 换一批由服务端批次池轮换，无需轮换种子重新调模型
        List<String> byModel = ragChatService.suggestQuestions(SUGGEST_SEEDS, Math.max(1, Math.min(limit, 8)), refresh);
        if (!byModel.isEmpty()) return byModel;

        // 模型不可用时回退规则：从真实片段提炼主题套不同问法，仍比只套标题好
        LinkedHashSet<String> out = new LinkedHashSet<>();
        int base = (int) (System.currentTimeMillis() / 60000) % SUGGEST_SEEDS.length;
        int variant = (int) (System.currentTimeMillis() / 60000) % 5;
        for (int k = 0; k < 3 && out.size() < limit; k++) {
            String seed = SUGGEST_SEEDS[(base + k) % SUGGEST_SEEDS.length];
            for (Document d : ragChatService.sampleChunks(seed, 3)) {
                String q = questionFromChunk(d.getText(), variant + out.size());
                if (q != null && q.length() >= 10 && q.length() <= 60) out.add(q);
                if (out.size() >= limit * 2) break;
            }
        }
        // 片段不足时回退到文档标题（仍带不同问法），保证首页不空
        if (out.size() < limit) {
            for (Map<String, Object> d : ragChatService.visibleDocuments()) {
                String name = String.valueOf(d.getOrDefault("fileName", "")).trim();
                if (name.isEmpty() || "null".equals(name)) continue;
                String baseName = name.replaceAll("\\.[^.]+$", "").replaceAll("[_\\-]", " ").trim();
                if (baseName.isEmpty()) continue;
                out.add(String.format("《%s》中有哪些关键要求？", baseName));
                if (out.size() >= limit) break;
            }
        }
        return new ArrayList<>(out).stream().limit(Math.max(1, Math.min(limit, 8))).toList();
    }

    /**
     * 查看当前分支的历史记录（线性链，兼容原有问答页）。
     */
    @GetMapping("/history")
    public List<HistoryMessageVO> history(@RequestParam String sessionId) {
        assertOwned(sessionId);
        return toHistory(treeStore.historyList(sessionId));
    }

    /**
     * 清空某会话的整棵树（所有分支一起删）。
     */
    @DeleteMapping("/history")
    public ChatSessionActionVO clear(@RequestParam String sessionId) {
        treeStore.clear(sessionId);
        return new ChatSessionActionVO(null, null, sessionId, null, true);
    }

    // ==================== 会话清单（永久存储） ====================
    // 侧栏的会话列表以前只存在浏览器 localStorage，换设备/清缓存就全没了。
    // 现在清单落 PostgreSQL，Redis 只负责消息内容：清缓存后清单还在、点开还能读回历史。

    /**
     * 首屏引导：只返回会话清单。消息由 /api/chat/history 按需拉当前会话，
     * 不再一次把全部会话的历史灌进前端（实测 17 会话 × 30 条 = 248KB，
     * 其中 16 个会话的消息根本用不到，还和随后的 history 请求重复）。
     */
    @GetMapping("/bootstrap")
    public List<SessionItemVO> bootstrap() {
        return toSessions(sessionStore.list());
    }

    /**
     * 提问框可选模型：所有有 chat:use 的角色都能看，内容由管理员在模型设置里配置。
     * 只返回 id/名称/模型标识，绝不带 base-url 与 api-key 等敏感信息。
     */
    @GetMapping("/models")
    public List<ModelVO> chatModels() {
        List<ModelVO> out = new ArrayList<>();
        for (var c : models.findAll()) {
            if (!"CHAT".equalsIgnoreCase(c.getType()) || !c.isActive() || !c.isEnabled()) continue;
            out.add(new ModelVO(c.getId(), c.getName(), c.getModel(), c.isActive(), c.isDefault(),
                    c.getContextWindow(), c.getContextWindows()));
        }
        return out;
    }

    /**

     * 当前账号的全部会话，按最近更新倒序

     */
    @GetMapping("/sessions")
    public List<SessionItemVO> sessions() {
        return toSessions(sessionStore.list());
    }

    /**

     * 新建会话（幂等：同一个 sessionId 重复提交只刷新时间）

     */
    @PostMapping("/sessions")
    public ChatSessionActionVO createSession(@Valid @RequestBody ChatSessionCreateDTO body) {
        String id = body.sessionId().trim();
        sessionStore.upsert(id, body.title() == null ? "" : body.title());
        return new ChatSessionActionVO(null, true, id, null, null);
    }

    /**

     * 刷新会话：补标题（仅在原标题为空时生效）并更新时间戳

     */
    @PutMapping("/sessions/{sessionId}")
    public ChatSessionActionVO touchSession(@PathVariable String sessionId,
                                           @Valid @RequestBody(required = false) ChatSessionUpdateDTO body) {
        String title = body == null ? null : body.title();
        if (title == null || title.isBlank()) {
            sessionStore.upsert(sessionId, "");
        } else {
            sessionStore.rename(sessionId, title);
        }
        return new ChatSessionActionVO(null, true, sessionId, null, null);
    }

    /**

     * 删除会话：清单行与消息树一起删，避免"列表没了，内容还占着 Redis"

     */
    @DeleteMapping("/sessions/{sessionId}")
    public ChatSessionActionVO deleteSession(@PathVariable String sessionId) {
        treeStore.clear(sessionId);
        boolean removed = sessionStore.delete(sessionId);
        return new ChatSessionActionVO(null, true, sessionId, removed, null);
    }

    /**

     * 当前身份可见的工具清单及是否有权调用（作品集演示工具权限治理）

     */
    @GetMapping("/tools")
    public List<ToolVO> tools() {
        return toTools(toolPermissions.listForCurrentUser());
    }

    /**
     * 查询当前用户的上下文窗口偏好及可选档位。
     * 类级 @RequirePermission(CHAT_USE) 已覆盖，所有能问答的用户都可读取自己的偏好。
     *
     * @return 当前用户的上下文窗口设置
     */
    @GetMapping("/my-context-window")
    public ContextWindowVO myContextWindow() {
        return ragChatService.myContextWindow();
    }

    /**
     * 保存当前用户的上下文窗口偏好（只对当前用户生效，不影响其他用户和全局模型配置）。
     * 只能选模型设置里配置的可选档位，越界值返回 400。
     *
     * @param dto 窗口设置请求体
     * @return 保存后的当前用户上下文窗口设置
     */
    @PutMapping("/my-context-window")
    public ContextWindowVO updateMyContextWindow(@Valid @RequestBody ContextWindowUpdateDTO dto) {
        if (!ragChatService.saveMyContextWindow(dto.contextWindow())) {
            throw BizException.badRequest("上下文窗口不在模型可选档位内");
        }
        return ragChatService.myContextWindow();
    }

    private static List<SessionItemVO> toSessions(List<Map<String, Object>> rows) {
        List<SessionItemVO> out = new ArrayList<>();
        for (Map<String, Object> m : rows) {
            out.add(new SessionItemVO(str(m.get("id")), str(m.get("title")),
                    longOf(m.get("createdAt")), longOf(m.get("updatedAt"))));
        }
        return out;
    }

    private static List<ToolVO> toTools(List<Map<String, Object>> rows) {
        List<ToolVO> out = new ArrayList<>();
        for (Map<String, Object> m : rows) {
            out.add(new ToolVO(str(m.get("tool")), str(m.get("description")), (Boolean) m.get("allowed"),
                    strSet(m.get("allowUsers")), strSet(m.get("allowGroups"))));
        }
        return out;
    }

    private static List<HistoryMessageVO> toHistory(List<Map<String, Object>> rows) {
        List<HistoryMessageVO> out = new ArrayList<>();
        for (Map<String, Object> m : rows) {
            List<SourceVO> sources = new ArrayList<>();
            if (m.get("sources") instanceof List<?> list) {
                for (Object o : list) {
                    if (o instanceof Map<?, ?> s) {
                        sources.add(new SourceVO(str(s.get("fileName")), str(s.get("chunkIndex")),
                                str(s.get("preview"))));
                    }
                }
            }
            out.add(new HistoryMessageVO(str(m.get("role")), str(m.get("content")), str(m.get("ts")),
                    str(m.get("id")), str(m.get("parentId")), sources, toUsage(m.get("usage"))));
        }
        return out;
    }

    private static UsageVO toUsage(Object raw) {
        if (!(raw instanceof Map<?, ?> u)) return null;
        ContextBreakdownVO breakdown = new ContextBreakdownVO(
                longOf(breakdownOf(u, "system")), longOf(breakdownOf(u, "history")),
                longOf(breakdownOf(u, "retrieval")), longOf(breakdownOf(u, "question")),
                longOf(breakdownOf(u, "tools")));
        return new UsageVO(intOf(u.get("promptTokens")), intOf(u.get("completionTokens")),
                intOf(u.get("totalTokens")), str(u.get("model")), longOf(u.get("durationMs")),
                breakdown, (Boolean) u.get("usedTool"));
    }

    private static Object breakdownOf(Map<?, ?> usage, String key) {
        Object cb = usage.get("contextBreakdown");
        return cb instanceof Map<?, ?> m ? m.get(key) : null;
    }

    private static Set<String> strSet(Object v) {
        if (!(v instanceof Set<?> set)) return Set.of();
        Set<String> out = new LinkedHashSet<>();
        for (Object o : set) out.add(String.valueOf(o));
        return out;
    }

    private static String str(Object v) { return v == null ? null : String.valueOf(v); }

    private static Long longOf(Object v) { return v instanceof Number n ? n.longValue() : null; }

    private static Integer intOf(Object v) { return v instanceof Number n ? n.intValue() : null; }
}
