package com.joylin.waterkb.common;

import java.util.regex.Pattern;

/**
 * 多轮对话上下文消解：把「需要 / 继续 / 展开」这类无实义的简短确认，
 * 用上一轮的议题改写，避免拿"需要"两个字去检索知识库导致答非所问。
 */
public final class ConversationContextResolver {

    /**
     * 极短句阈值：不超过 6 个字的问题不可能独立表达完整业务意图。
     */
    private static final int ULTRA_SHORT = 6;

    /**
     * 省略主语的追问：只有疑问方向，没有说明在问什么对象。
     */
    private static final Pattern ELLIPTICAL = Pattern.compile(
            "^(怎么|如何|为什么|为何|哪些|什么|哪个|哪几|有什么|有哪些|有无|能否|可不可以|具体|详细|还有|那么|然后|接着|再)");

    private ConversationContextResolver() {
    }

    /**
     * 列举型提问：要求把「有哪些/分别是什么」全部列出来。
     * 这类问题单看某一片段都能回答一小部分，但 rerank 会认为「只讲一个接口的片段回答不全」
     * 而给低分，最终只剩一条——必须放宽召回，先把相关片段全拿上来再让模型汇总。
     */
    private static final Pattern ENUMERATION = Pattern.compile(
            "有哪些|有什么|哪些|分别|各自|全部|所有|列出|列举|对应的?(入参|出参|参数|字段|接口)|"
                    + "几个接口|多少个接口|都是什么|是什么");

    /**
     * 是否为列举型提问。
     */
    public static boolean isEnumerationQuestion(String question) {
        if (question == null) {
            return false;
        }
        return ENUMERATION.matcher(question).find();
    }

    /**
     * 该问题是否需要借助上一轮上下文才能理解。
     * 判据是句子的信息量（长度）与句法形式（疑问词开头），不再枚举「需要/继续/展开」等同义词——
     * 任何 6 字以内的句子都缺乏独立主语，任何以疑问词开头的短句都省略了被问对象。
     */
    public static boolean needsContext(String question) {
        if (question == null) {
            return false;
        }
        String q = normalize(question);
        if (q.isEmpty()) {
            return false;
        }
        if (q.length() <= ULTRA_SHORT) {
            return true;
        }
        return q.length() <= 18 && ELLIPTICAL.matcher(q).find();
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
