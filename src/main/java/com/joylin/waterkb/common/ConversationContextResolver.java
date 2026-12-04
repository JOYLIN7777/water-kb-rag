package com.joylin.waterkb.common;

import java.util.regex.Pattern;

/**
 * 多轮对话上下文消解：把「需要 / 继续 / 展开」这类无实义的简短确认，
 * 用上一轮的议题改写，避免拿"需要"两个字去检索知识库导致答非所问。
 */
public final class ConversationContextResolver {

    private static final Pattern BARE_CONFIRM = Pattern.compile(
            "需要|要|好的|好|可以|是的|嗯|行|继续|请继续|接着说|说吧|来吧|展开|展开说|"
                    + "详细说|生成吧|写吧|开始吧|请开始|确认|对|ok|okay|yes");

    /**
     * 省略主语的追问：只有疑问方向，没有说明在问什么对象。
     */
    private static final Pattern ELLIPTICAL = Pattern.compile(
            "^(怎么|如何|为什么|为何|哪些|什么|哪个|哪几|有什么|有哪些|有无|能否|可不可以|具体|详细|还有|那么|然后|接着|再)");

    private ConversationContextResolver() {
    }

    /**
     * 是否为无实义的简短确认（归一化标点空白后最多 12 字）
     */
    public static boolean isBareConfirmation(String question) {
        if (question == null) {
            return false;
        }
        String q = normalize(question);
        return q.length() <= 12 && BARE_CONFIRM.matcher(q).matches();
    }

    /**
     * 是否为省略主语的追问（如「怎么对接」「有什么用」「有哪些」）。
     * 这类问题字数很短、以疑问词开头，单拿去检索会命中完全无关的文档。
     */
    public static boolean isEllipticalFollowUp(String question) {
        if (question == null) {
            return false;
        }
        String q = normalize(question);
        if (q.isEmpty() || q.length() > 18) {
            return false;
        }
        return ELLIPTICAL.matcher(q).find();
    }

    /**
     * 用上一轮用户问题补全追问的主语，检索词 =「上一轮议题 + 当前追问」。
     */
    public static String augmentQuery(String question, String history) {
        String topic = lastUserTopic(history);
        if (topic == null || topic.isBlank() || question == null) {
            return question;
        }
        String q = question.trim();
        if (topic.contains(q) || q.contains(topic)) {
            return question;
        }
        // 议题过长会稀释当前追问的检索意图，截断到 40 字
        String t = topic.length() > 40 ? topic.substring(0, 40) : topic;
        return t + " " + q;
    }

    /**
     * 取历史里最后一条用户提问（已去标点、限长）。
     */
    public static String lastUserTopic(String history) {
        if (history == null || history.isBlank()) {
            return null;
        }
        String last = null;
        for (String line : history.split("\\R")) {
            if (line.startsWith("用户：")) {
                last = line.substring(3).trim();
            }
        }
        return last;
    }

    /**
     * 用上一轮议题改写简短确认的检索词。
     * history 每行形如「用户：xxx」「助手：yyy」，取最后一轮的提议句或用户上一问。
     */
    public static String rewriteQuery(String question, String history) {
        if (question == null) {
            return question;
        }
        if (history == null || history.isBlank()) {
            return question;
        }
        String lastUser = null, lastAssistant = null;
        for (String line : history.split("\\R")) {
            if (line.startsWith("用户：")) {
                lastUser = line.substring(3).trim();
                lastAssistant = null;
            }
            else if (line.startsWith("助手：")) lastAssistant = line.substring(3).trim();
        }
        if (lastAssistant != null && !lastAssistant.isBlank()) {
            String proposal = extractProposal(lastAssistant);
            if (proposal != null) {
                return proposal;
            }
        }
        if (lastUser != null && !lastUser.isBlank()) {
            return lastUser;
        }
        return question;
    }

    /**
     * 从助手回复末尾几句中提取提议（是否/要不要/需要我/可以帮你…）
     */
    public static String extractProposal(String assistantText) {
        if (assistantText == null) {
            return null;
        }
        String[] parts = assistantText.split("(?<=[。！？!?；;])\\s*");
        for (int i = parts.length - 1; i >= Math.max(0, parts.length - 3); i--) {
            String s = parts[i].trim();
            if (s.matches(".*(是否|要不要|需要我|可以帮你|要不要我|我来帮你).*[？?]?$")) {
                return s.replaceAll("[？?。！!]$", "");
            }
        }
        return null;
    }

    private static String normalize(String s) {
        return s.trim().replaceAll("[。！!？?，,、~\\s]", "").toLowerCase();
    }
}
