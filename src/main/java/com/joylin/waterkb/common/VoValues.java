package com.joylin.waterkb.common;

import java.util.List;

/**
 * 出参取值转换：把 Mapper 返回的松散类型收敛成 VO 需要的类型。
 */
public final class VoValues {

    private VoValues() {
    }

    /**
     * 转字符串，null 视为空串。
     */
    public static String str(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    /**
     * 转字符串，null 保持 null。
     */
    public static String objStr(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    /**
     * 转长整型。
     */
    public static Long asLong(Object v) {
        return v instanceof Number n ? n.longValue() : null;
    }

    /**
     * 转整型。
     */
    public static Integer asInt(Object v) {
        return v instanceof Number n ? n.intValue() : null;
    }

    /**
     * 转字符串列表。
     */
    public static List<String> strListOf(Object v) {
        return v instanceof List<?> list ? list.stream().map(String::valueOf).toList() : List.of();
    }

    /**
     * 转 int，null 或非法值返回 0。
     */
    public static int intOf(Object v) {
        if (v == null) {
            return 0;
        }
        if (v instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
