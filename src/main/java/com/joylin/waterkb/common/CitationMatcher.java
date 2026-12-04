package com.joylin.waterkb.common;

import org.springframework.ai.document.Document;

import java.util.ArrayList;
import java.util.List;

/**
 * 引用归因：判断回答实际用到了哪些检索片段。
 *
 * 不要求模型在正文标注编号（现有 prompt 明确禁止出现片段编号），
 * 而是用「片段内容有多少出现在回答里」反推——被引用的资料一定会带上它的
 * 数字、术语或原句，没被用到的片段与回答几乎没有公共串。
 */
public final class CitationMatcher {

    /**
     * 比对用的连续字符窗口：中文里 6 个字基本能代表一个完整概念。
     */
    private static final int GRAM = 6;

    /**
     * 窗口滑动步长：跳着取即可，没必要逐字。
     */
    private static final int STEP = 3;

    /**
     * 覆盖率下限：低于该比例视为未引用。
     */
    private static final double THRESHOLD = 0.08;

    /**
     * 模型在正文里标注的片段序号：[1]、[2]，兼容全角【1】。
     */
    private static final java.util.regex.Pattern MARKER =
            java.util.regex.Pattern.compile("\\[(\\d{1,2})]|【(\\d{1,2})】");

    private CitationMatcher() {
    }

    /**
     * 解析回答中标注过的片段序号（1 基），去重并按升序返回。
     */
    public static List<Integer> markerIndexes(String answer) {
        if (answer == null || answer.isBlank()) {
            return List.of();
        }
        java.util.TreeSet<Integer> out = new java.util.TreeSet<>();
        java.util.regex.Matcher m = MARKER.matcher(answer);
        while (m.find()) {
            String num = m.group(1) != null ? m.group(1) : m.group(2);
            out.add(Integer.parseInt(num));
        }
        return new ArrayList<>(out);
    }

    /**
     * 优先按模型标注的序号取片段；没有任何有效标注时退回内容重合度反推。
     */
    public static List<Document> resolve(List<Document> hits, String answer) {
        if (hits == null || hits.isEmpty()) {
            return List.of();
        }
        List<Integer> indexes = markerIndexes(answer);
        if (!indexes.isEmpty()) {
            List<Document> out = new ArrayList<>();
            for (Integer index : indexes) {
                if (index != null && index >= 1 && index <= hits.size()) {
                    out.add(hits.get(index - 1));
                }
            }
            if (!out.isEmpty()) {
                return out;
            }
        }
        return cited(hits, answer);
    }

    /**
     * 从候选中挑出回答真正用到的片段；一个都没命中时退回全部，避免误删。
     */
    public static List<Document> cited(List<Document> hits, String answer) {
        if (hits == null || hits.size() <= 1 || answer == null || answer.isBlank()) {
            return hits == null ? List.of() : hits;
        }
        List<Document> out = new ArrayList<>();
        for (Document d : hits) {
            if (coverage(d.getText(), answer) >= THRESHOLD) {
                out.add(d);
            }
        }
        return out.isEmpty() ? hits : out;
    }

    /**
     * 片段内容在回答中的 6-gram 覆盖率。
     */
    static double coverage(String chunk, String answer) {
        if (chunk == null || chunk.isBlank()) {
            return 0;
        }
        String c = chunk.replaceAll("\\s+", "");
        String a = answer.replaceAll("\\s+", "");
        if (c.length() < GRAM) {
            return a.contains(c) ? 1 : 0;
        }
        int hit = 0;
        int total = 0;
        for (int i = 0; i + GRAM <= c.length(); i += STEP) {
            total++;
            if (a.contains(c.substring(i, i + GRAM))) {
                hit++;
            }
        }
        return total == 0 ? 0 : (double) hit / total;
    }
}
