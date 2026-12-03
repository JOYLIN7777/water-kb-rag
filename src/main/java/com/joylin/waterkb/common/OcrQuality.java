package com.joylin.waterkb.common;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * OCR结果质量判定。
 */
public final class OcrQuality {

    private OcrQuality() {
    }

    /**
     * 是否为明显无效的 OCR 结果。
     * 保守判定，只拦"无中文 + 很短 + 有意义字符占比低"的极端噪声，
     * 避免误杀纯英文文档或正常短标注。
     */
    public static boolean isGarbage(String text) {
        if (text == null) {
            return true;
        }
        String s = text.trim();
        if (s.isEmpty()) {
            return true;
        }
        if (s.length() > 100) {
            return false;              // 长文本基本不会是纯噪声
        }

        int chinese = 0, alnum = 0, meaningful = 0;
        for (char c : s.toCharArray()) {
            if (c >= '\u4e00' && c <= '\u9fff') {
                chinese++;
                meaningful++;
            }
            else if (Character.isLetterOrDigit(c)) {
                alnum++;
                meaningful++;
            }
        }
        if (chinese > 0) {
            return false;                    // 有中文就认为有效
        }
        int total = s.replaceAll("\\s", "").length();
        if (total == 0) {
            return true;
        }
        if (meaningful * 2 < total) {
            return true;           // 有意义字符不到一半 → 噪声
        }
        // 无中文时再查"碎片化"：工程图 OCR 常是 "ES ee nage s i Su" 这种 1-4 字母碎片，
        // 正常英文文档是连续长单词。若字母段平均长度 <=3 且没有中文，判为噪声。
        Matcher m = Pattern.compile("[A-Za-z]+").matcher(s);
        int segments = 0, totalLetters = 0;
        while (m.find()) {
            segments++;
            totalLetters += m.group().length();
        }
        return segments >= 3 && (double) totalLetters / segments <= 3;
    }
}
