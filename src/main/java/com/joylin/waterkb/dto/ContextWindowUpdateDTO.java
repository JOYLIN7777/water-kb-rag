package com.joylin.waterkb.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * 更新当前用户上下文窗口偏好的请求体。
 * 偏好按「用户 + 模型」隔离；modelId 为空表示当前激活模型。
 * 用户只能选模型设置里配置的可选档位，后端会校验写入值是否属于该模型。
 */
public record ContextWindowUpdateDTO(
        /**
         * 上下文窗口大小。
         */
        @NotNull(message = "上下文窗口不能为空")
        @Min(value = 32000, message = "上下文窗口不能小于 32000")
        @Max(value = 960000, message = "上下文窗口不能大于 960000")
        Integer contextWindow,
        /**
         * 目标对话模型；为空表示当前激活模型。
         */
        Long modelId) {
}
