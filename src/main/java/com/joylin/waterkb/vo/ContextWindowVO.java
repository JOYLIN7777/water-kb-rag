package com.joylin.waterkb.vo;

import java.util.List;

/** 当前用户上下文窗口偏好出参（含可选档位）。 */
public record ContextWindowVO(
        /** 当前生效的上下文窗口大小（tokens）；未设置时为系统默认 128000 */
        int contextWindow,
        /** 可选窗口档位（tokens），来自当前激活 CHAT 模型的可选档位配置 */
        List<Integer> contextWindows,
        /** 是否尚未设置用户偏好、走系统默认值 */
        boolean defaulted) {

    /** 构造时保证可选档位非空 */
    public ContextWindowVO {
        contextWindows = contextWindows == null ? List.of() : contextWindows;
    }
}
