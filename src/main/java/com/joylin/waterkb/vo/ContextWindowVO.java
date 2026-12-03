package com.joylin.waterkb.vo;

import java.util.List;

/**
 * 当前用户上下文窗口偏好。
 */
public record ContextWindowVO(
        /**
         * 当前生效的窗口大小。
         */
        int contextWindow,
        /**
         * 可选窗口档位。
         */
        List<Integer> contextWindows,
        /**
         * 是否使用系统默认值。
         */
        boolean defaulted) {

    /**
     * 构造时保证档位非空。
     */
    public ContextWindowVO {
        contextWindows = contextWindows == null ? List.of() : contextWindows;
    }
}
