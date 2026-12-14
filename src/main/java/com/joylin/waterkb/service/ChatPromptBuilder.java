package com.joylin.waterkb.service;

import com.joylin.waterkb.config.RagProperties;
import com.joylin.waterkb.mapper.ConversationTreeStore;
import com.joylin.waterkb.model.TreeNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 提示词与历史上下文构建。
 */
@Service
public class ChatPromptBuilder {

    private static final Logger log = LoggerFactory.getLogger(ChatPromptBuilder.class);

    /**
     * 水文站点名匹配模式。
     */
    private static final Pattern STATION_PATTERN =
            Pattern.compile("([\\u4e00-\\u9fa5]{2,10}(?:水库|水闸|泵站|水文站))");

    private final ToolPermissionRegistry toolPermissions;
    private final ConversationTreeStore historyStore;
    private final RagProperties props;
    private final ConversationSummaryService summaryService;

    @org.springframework.beans.factory.annotation.Autowired
    public ChatPromptBuilder(ToolPermissionRegistry toolPermissions,
                             ConversationTreeStore historyStore,
                             RagProperties props,
                             ConversationSummaryService summaryService) {
        this.toolPermissions = toolPermissions;
        this.historyStore = historyStore;
        this.props = props;
        this.summaryService = summaryService;
    }

    /** 兼容老测试：无压缩服务时压缩开关强制视为关闭，行为与改造前一致。 */
    public ChatPromptBuilder(ToolPermissionRegistry toolPermissions,
                             ConversationTreeStore historyStore,
                             RagProperties props) {
        this(toolPermissions, historyStore, props, null);
    }

    /**
     * 带压缩信息的历史链结果。
     *
     * @param text       最终注入 prompt 的历史文本（摘要在前，原文在后）
     * @param compressed 被摘要覆盖的消息条数，0 表示本轮没压缩
     * @param localOnly  是否只做了本地折叠（未调用大模型）
     */
    public record HistoryChain(String text, int compressed, boolean localOnly) {
    }

    /**
     * 用户确认查询时的引导。
     */
    public String applyToolConfirmation(String systemPrompt, String question, String history) {
        String directive = toolConfirmDirective(question, history);
        if (directive == null) {
            return systemPrompt;
        }
        String denied = toolPermissions.denyReason(ToolPermissionRegistry.TOOL_WATER_QUERY);
        if (denied != null) {
            log.info("用户确认查询但工具权限不足：{}", denied);
            return systemPrompt + "\n\n【工具权限提示】当前账号没有实时水情查询权限。"
                    + "请用用户视角简明告知对方，并建议联系管理员开通；"
                    + "不要暴露工具名、权限码等技术细节，不要声称已经查到数据。";
        }
        return systemPrompt + "\n\n" + directive;
    }

    /**
     * 取祖先链上最近一次回答所引用的文档名。
     * 追问时用文档名做检索主题，比整句拼接更容易命中同一份文档。
     */
    public List<String> lastCitedFiles(String sessionId, String parentId) {
        try {
            List<TreeNode> nodes = parentId == null || parentId.isBlank()
                    ? historyStore.path(sessionId)
                    : historyStore.pathTo(sessionId, parentId);
            for (int i = nodes.size() - 1; i >= 0; i--) {
                TreeNode n = nodes.get(i);
                if (!"assistant".equals(n.role()) || n.sources() == null || n.sources().isEmpty()) {
                    continue;
                }
                Set<String> names = new LinkedHashSet<>();
                for (Map<String, Object> source : n.sources()) {
                    Object name = source.get("fileName");
                    if (name != null && !String.valueOf(name).isBlank()) {
                        names.add(String.valueOf(name));
                    }
                }
                if (!names.isEmpty()) {
                    return new ArrayList<>(names);
                }
            }
        } catch (Exception e) {
            log.warn("读取上一轮引用文档失败：{}", e.getMessage());
        }
        return List.of();
    }

    /**
     * 取祖先链上最后一条用户提问，用于追问补全的兜底（历史裁剪为空时仍能拿到上一问）。
     */
    public String lastUserQuestion(String sessionId, String parentId) {
        try {
            List<TreeNode> nodes = parentId == null || parentId.isBlank()
                    ? historyStore.path(sessionId)
                    : historyStore.pathTo(sessionId, parentId);
            for (int i = nodes.size() - 1; i >= 0; i--) {
                TreeNode n = nodes.get(i);
                if (!"user".equals(n.role()) || n.content() == null) {
                    continue;
                }
                // 过滤图片位置占位符后为空，说明上一问是"纯图提问"，跳过继续往前找
                String text = n.content().replace("\uE000", "").trim();
                if (!text.isEmpty()) {
                    return text;
                }
            }
        } catch (Exception e) {
            log.warn("读取上一问失败：{}", e.getMessage());
        }
        return null;
    }

    /**
     * 取祖先链文本（不压缩，兼容原有调用）。
     */
    public String historyChainText(String sessionId, String parentId, int windowTokens) {
        return historyChain(sessionId, parentId, windowTokens).text();
    }

    /**
     * 最近一轮真实上下文占用率（promptTokens / 窗口），与前端圆环同源。
     * 行业做法：接近窗口上限才压缩，平时不压。历史节点里没有 usage（首轮/降级）时为 0。
     */
    public double lastUsageRatio(String sessionId, String parentId, int windowTokens) {
        if (windowTokens <= 0) {
            return 0;
        }
        try {
            List<TreeNode> nodes = parentId == null || parentId.isBlank()
                    ? historyStore.path(sessionId)
                    : historyStore.pathTo(sessionId, parentId);
            for (int i = nodes.size() - 1; i >= 0; i--) {
                TreeNode n = nodes.get(i);
                if (!"assistant".equals(n.role()) || n.usage() == null) {
                    continue;
                }
                Object raw = n.usage().get("promptTokens");
                if (raw instanceof Number number) {
                    return number.doubleValue() / windowTokens;
                }
            }
        } catch (Exception e) {
            log.warn("读取上一轮占用率失败，按 0 处理：{}", e.getMessage());
        }
        return 0;
    }

    /**
     * 本轮将被压缩的旧消息。仅在占用率达到阈值时才返回，否则空列表（平时不压缩）。
     * 纯读、无副作用。
     */
    public List<TreeNode> compressionTarget(String sessionId, String parentId, int windowTokens) {
        if (!props.isContextCompressionEnabled() || summaryService == null || windowTokens <= 0) {
            return List.of();
        }
        // 行业判据：占用率到位才压，与圆环同源（改前用历史字符预算，导致圆环没满也每轮压）
        if (lastUsageRatio(sessionId, parentId, windowTokens) < props.getContextCompressionThreshold()) {
            return List.of();
        }
        try {
            List<TreeNode> nodes = parentId == null || parentId.isBlank()
                    ? historyStore.path(sessionId)
                    : historyStore.pathTo(sessionId, parentId);
            int budgetChars = Math.max(800, (int) (windowTokens * props.getHistoryBudgetRatio() / 1.5));
            int maxTurns = Math.max(1, Math.min(nodes.size() / 2, props.getHistoryMaxTurns() * 8));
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
            int protectedChars = props.getContextCompressionProtectedTurns() * 2;
            int cutEnd = Math.max(0, from - protectedChars);
            return cutEnd > 0 ? new ArrayList<>(nodes.subList(0, cutEnd)) : List.of();
        } catch (Exception e) {
            log.warn("读取压缩目标失败，按不压缩处理：{}", e.getMessage());
            return List.of();
        }
    }

    /**
     * 取祖先链文本，超出预算时把旧历史压缩成摘要。
     *
     * 压缩只影响"这一轮送模型的文本"，不改消息树。
     * 保护最近 N 轮原文不参与摘要——业务问答的关键数值多在最近几轮，摘要会丢细节。
     */
    public HistoryChain historyChain(String sessionId, String parentId, int windowTokens) {
        try {
            List<TreeNode> nodes = parentId == null || parentId.isBlank()
                    ? historyStore.path(sessionId)
                    : historyStore.pathTo(sessionId, parentId);
            int budgetChars = Math.max(800, (int) (windowTokens * props.getHistoryBudgetRatio() / 1.5));
            int maxTurns = Math.max(1, Math.min(nodes.size() / 2, props.getHistoryMaxTurns() * 8));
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
                return new HistoryChain("（无）", 0, true);
            }

            StringBuilder sb = new StringBuilder();
            int compressed = 0;
            boolean localOnly = true;

            // 被预算截断的旧消息：nodes[0, from)。保护最近 N 轮原文不参与压缩。
            // 压缩本身（本地折叠/LLM 摘要）是省 token 的常规手段，静默执行；
            // 只有真正调大模型时前端才提示（由 RagChatService 的 needsModelSummary 判定）。
            int protectedChars = props.getContextCompressionProtectedTurns() * 2;
            int cutEnd = Math.max(0, from - protectedChars);
            // 占用率到位才压缩（行业做法），平时只做预算内截断，不摘要
            if (props.isContextCompressionEnabled() && summaryService != null && cutEnd > 0
                    && lastUsageRatio(sessionId, parentId, windowTokens) >= props.getContextCompressionThreshold()) {
                List<TreeNode> old = nodes.subList(0, cutEnd);
                ConversationSummaryService.SummaryResult summary =
                        summaryService.compress(old, sessionId);
                if (summary.hasContent()) {
                    sb.append(summary.summary()).append("\n\n【以下为最近的完整对话】\n");
                    compressed = summary.compressed();
                    localOnly = summary.localOnly();
                }
                from = cutEnd;   // 被摘要覆盖的旧消息不再重复输出原文
            }

            for (TreeNode n : nodes.subList(from, nodes.size())) {
                // \uE000 是前端记录的"图片位置"占位符（私用区字符），只用于界面还原图片，
                // 绝不能进模型上下文——否则模型会看到一串不可见怪字符
                String content = n.content() == null ? "" : n.content().replace("\uE000", "");
                if (!"user".equals(n.role())) {
                    content = content.replaceAll("[^。；\n]{0,40}为null[^。；\n]{0,40}(?:（[^）]*）)?", "");
                    content = content.replaceAll("[^。；\n]{0,40}返回值为null[^。；\n]{0,20}", "");
                    content = content.replaceAll("（当前无实测数据[^）]*）", "");
                    content = content.replaceAll("（库中暂无实测数据[^）]*）", "");
                }
                sb.append("user".equals(n.role()) ? "用户" : "助手").append("：")
                        .append(content).append('\n');
            }
            log.debug("历史上下文裁剪：window={} chars={}/{} turns={} compressed={}",
                    windowTokens, used, budgetChars, turns, compressed);
            String text = sb.length() > 0 ? sb.toString() : "（无）";
            return new HistoryChain(text, compressed, localOnly);
        } catch (Exception e) {
            log.warn("读取对话树上下文失败，按无历史处理", e);
            return new HistoryChain("（无）", 0, true);
        }
    }

    /**
     * 识别用户对上一轮工具提议的确认。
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
        String station = extractStation(history + "\n" + question);
        boolean waterContext = h.contains("工具") || h.contains("水情") || h.contains("水位")
                || h.contains("流量") || h.contains("闸") || h.contains("水库");
        if (station == null && !waterContext) {
            return null;
        }
        return "【用户已确认】用户刚刚明确表示需要查询真实水情数据。"
                + (station == null
                        ? "请优先调用固定站点的查询工具；若上文没有明确站点，请先问用户要查哪个站点。"
                        : "请优先调用固定站点的查询工具查询「" + station
                                + "」，查不到再用 queryHydrologyData 走 jdbc 兜底。")
                + "工具没返回数据就如实说明库中暂无实测数据，禁止编造或使用模拟数据。";
    }

    /**
     * 从文本中提取水文站名。
     */
    private static String extractStation(String text) {
        if (text == null) {
            return null;
        }
        Matcher m = STATION_PATTERN.matcher(text);
        return m.find() ? m.group(1) : null;
    }
}
