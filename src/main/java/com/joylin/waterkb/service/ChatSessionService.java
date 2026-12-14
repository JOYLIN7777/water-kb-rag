package com.joylin.waterkb.service;

import com.joylin.waterkb.model.TreeNode;

import com.joylin.waterkb.mapper.ChatSessionRow;

import com.joylin.waterkb.mapper.DocumentSummaryRow;

import com.joylin.waterkb.common.exception.BizException;
import com.joylin.waterkb.dto.chat.ChatSessionCreateDTO;
import com.joylin.waterkb.dto.chat.ChatSessionUpdateDTO;
import com.joylin.waterkb.mapper.ChatSessionStore;
import com.joylin.waterkb.mapper.ConversationTreeStore;
import com.joylin.waterkb.mapper.ModelConfigRepository;
import com.joylin.waterkb.model.ModelConfig;
import com.joylin.waterkb.vo.ChatSessionActionVO;
import com.joylin.waterkb.vo.chat.ChatVO.ContextBreakdownVO;
import com.joylin.waterkb.vo.chat.ChatVO.HistoryMessageVO;
import com.joylin.waterkb.vo.chat.ChatVO.ModelVO;
import com.joylin.waterkb.vo.chat.ChatVO.SessionItemVO;
import com.joylin.waterkb.vo.chat.ChatVO.SourceVO;
import com.joylin.waterkb.vo.chat.ChatVO.ToolVO;
import com.joylin.waterkb.vo.chat.ChatVO.UsageVO;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 会话与问答辅助业务服务。
 */
@Service
public class ChatSessionService {

    /**
     * 推荐问题切入词。
     */
    private static final String[] SUGGEST_SEEDS = {
            "水库调度 汛限水位 防洪限制", "监测设备 布设 运维 预警", "闸门 启闭 操作规程 流量",
            "应急预案 响应 分级 处置", "水质 水生态 监测 评价", "工程 除险加固 设计 标准",
            "巡视检查 安全监测 巡检路线", "降雨 洪水 预报 调度方案"
    };

    private final ConversationTreeStore treeStore;
    private final ChatSessionStore sessionStore;
    private final ModelConfigRepository models;
    private final ToolPermissionRegistry toolPermissions;
    private final RagChatService ragChatService;

    public ChatSessionService(ConversationTreeStore treeStore, ChatSessionStore sessionStore,
                              ModelConfigRepository models, ToolPermissionRegistry toolPermissions,
                              RagChatService ragChatService) {
        this.treeStore = treeStore;
        this.sessionStore = sessionStore;
        this.models = models;
        this.toolPermissions = toolPermissions;
        this.ragChatService = ragChatService;
    }

    /**
     * 会话清单。
     */
    public List<SessionItemVO> sessions() {
        return toSessions(sessionStore.list());
    }

    /**
     * 当前分支历史。
     */
    public List<HistoryMessageVO> history(String sessionId) {
        assertOwned(sessionId);
        return toHistory(treeStore.historyList(sessionId));
    }

    /**
     * 清空会话。
     */
    public ChatSessionActionVO clear(String sessionId) {
        treeStore.clear(sessionId);
        return new ChatSessionActionVO(null, null, sessionId, null, true);
    }

    /**
     * 新建会话。
     */
    public ChatSessionActionVO createSession(ChatSessionCreateDTO body) {
        String id = body.sessionId().trim();
        sessionStore.upsert(id, body.title() == null ? "" : body.title());
        return new ChatSessionActionVO(null, true, id, null, null);
    }

    /**
     * 刷新会话。
     */
    public ChatSessionActionVO touchSession(String sessionId, ChatSessionUpdateDTO body) {
        String title = body == null ? null : body.title();
        if (title == null || title.isBlank()) {
            sessionStore.upsert(sessionId, "");
        } else {
            sessionStore.rename(sessionId, title);
        }
        return new ChatSessionActionVO(null, true, sessionId, null, null);
    }

    /**
     * 删除会话。
     */
    public ChatSessionActionVO deleteSession(String sessionId) {
        treeStore.clear(sessionId);
        boolean removed = sessionStore.delete(sessionId);
        return new ChatSessionActionVO(null, true, sessionId, removed, null);
    }

    /**
     * 可选对话模型。
     */
    public List<ModelVO> chatModels() {
        List<ModelVO> out = new ArrayList<>();
        for (ModelConfig c : models.findAll()) {
            if (!"CHAT".equalsIgnoreCase(c.getType()) || !c.isActive() || !c.isEnabled()) {
                continue;
            }
            out.add(new ModelVO(c.getId(), c.getName(), c.getModel(), c.isActive(), c.isDefault(),
                    c.getContextWindow(), c.getContextWindows()));
        }
        return out;
    }

    /**
     * 解析可用对话模型。
     */
    public ModelConfig resolveChatModel(Long modelId) {
        ModelConfig chosen = modelId == null ? models.findActive("CHAT") : models.findById(modelId);
        if (chosen == null || !"CHAT".equalsIgnoreCase(chosen.getType()) || !chosen.isEnabled()) {
            return null;
        }
        return chosen;
    }

    /**
     * 当前身份可见工具。
     */
    public List<ToolVO> tools() {
        return toTools(toolPermissions.listForCurrentUser());
    }

    /**
     * 首页推荐问题。
     */
    public List<String> suggestions(int limit, boolean refresh) {
        int size = Math.max(1, Math.min(limit, 8));
        List<String> byModel = ragChatService.suggestQuestions(SUGGEST_SEEDS, size, refresh);
        if (!byModel.isEmpty()) {
            return byModel;
        }

        LinkedHashSet<String> out = new LinkedHashSet<>();
        int base = (int) (System.currentTimeMillis() / 60000) % SUGGEST_SEEDS.length;
        int variant = (int) (System.currentTimeMillis() / 60000) % 5;
        for (int k = 0; k < 3 && out.size() < limit; k++) {
            String seed = SUGGEST_SEEDS[(base + k) % SUGGEST_SEEDS.length];
            for (Document d : ragChatService.sampleChunks(seed, 3)) {
                String q = questionFromChunk(d.getText(), variant + out.size());
                if (q != null && q.length() >= 10 && q.length() <= 60) {
                    out.add(q);
                }
                if (out.size() >= limit * 2) {
                    break;
                }
            }
        }
        if (out.size() < limit) {
            for (DocumentSummaryRow d : ragChatService.visibleDocuments()) {
                String name = String.valueOf(d.getFileName()).trim();
                if (name.isEmpty() || "null".equals(name)) {
                    continue;
                }
                String baseName = name.replaceAll("\\.[^.]+$", "").replaceAll("[_\\-]", " ").trim();
                if (baseName.isEmpty()) {
                    continue;
                }
                out.add(String.format("《%s》中有哪些关键要求？", baseName));
                if (out.size() >= limit) {
                    break;
                }
            }
        }
        return new ArrayList<>(out).stream().limit(size).toList();
    }

    private void assertOwned(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw BizException.badRequest("sessionId 不能为空");
        }
        if (!sessionStore.exists(sessionId)) {
            throw BizException.notFound("会话不存在或不属于当前账号");
        }
    }

    private String questionFromChunk(String text, int variant) {
        String t = String.valueOf(text == null ? "" : text)
                .replaceAll("【片段[^】]*】", " ").replaceAll("\\s+", " ").trim();
        if (t.length() < 12) {
            return "";
        }
        String[] parts = t.split("(?<=[。；！？])");
        String clause = parts.length > 0 ? parts[0].trim() : t;
        clause = clause.replaceAll("^[0-9一二三四五六七八九十、.．\\s]+", "").trim();
        if (clause.length() > 34 || clause.replaceAll("[^\\u4e00-\\u9fa5]", "").length() < 8) {
            return "";
        }
        if (clause.length() < 6) {
            return "";
        }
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

    private static List<SessionItemVO> toSessions(List<ChatSessionRow> rows) {
        List<SessionItemVO> out = new ArrayList<>();
        for (ChatSessionRow row : rows) {
            out.add(new SessionItemVO(str(row.getId()),
                    row.getTitle() == null ? "" : row.getTitle(),
                    row.getCreatedAt() == null ? 0L : row.getCreatedAt().getTime(),
                    row.getUpdatedAt() == null ? 0L : row.getUpdatedAt().getTime()));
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

    private static List<HistoryMessageVO> toHistory(List<TreeNode> nodes) {
        List<HistoryMessageVO> out = new ArrayList<>();
        for (TreeNode n : nodes) {
            List<SourceVO> sources = new ArrayList<>();
            if (n.sources() != null) {
                for (Map<String, Object> s : n.sources()) {
                    sources.add(new SourceVO(str(s.get("fileName")), str(s.get("chunkIndex")),
                            str(s.get("preview"))));
                }
            }
            out.add(new HistoryMessageVO(str(n.role()), str(n.content()), str(n.ts()),
                    str(n.id()), str(n.parentId()), sources, toUsage(n.usage()),
                    n.images() == null || n.images().isEmpty() ? null : n.images()));
        }
        return out;
    }

    private static UsageVO toUsage(Object raw) {
        if (!(raw instanceof Map<?, ?> u)) {
            return null;
        }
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
        if (!(v instanceof Set<?> set)) {
            return Set.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (Object o : set) {
            out.add(String.valueOf(o));
        }
        return out;
    }

    private static String str(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static Long longOf(Object v) {
        return v instanceof Number n ? n.longValue() : null;
    }

    private static Integer intOf(Object v) {
        return v instanceof Number n ? n.intValue() : null;
    }
}
