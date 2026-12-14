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

    public ChatPromptBuilder(ToolPermissionRegistry toolPermissions,
                             ConversationTreeStore historyStore,
                             RagProperties props) {
        this.toolPermissions = toolPermissions;
        this.historyStore = historyStore;
        this.props = props;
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
     * 取祖先链文本。
     */
    public String historyChainText(String sessionId, String parentId, int windowTokens) {
        try {
            List<TreeNode> nodes = parentId == null || parentId.isBlank()
                    ? historyStore.path(sessionId)
                    : historyStore.pathTo(sessionId, parentId);
            int budgetChars = Math.max(800, (int) (windowTokens * 0.2 / 1.5));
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
                return "（无）";
            }
            StringBuilder sb = new StringBuilder();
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
            log.debug("历史上下文按窗口动态裁剪：window={} chars={}/{} turns={}",
                    windowTokens, used, budgetChars, turns);
            return sb.length() > 0 ? sb.toString() : "（无）";
        } catch (Exception e) {
            log.warn("读取对话树上下文失败，按无历史处理", e);
            return "（无）";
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
