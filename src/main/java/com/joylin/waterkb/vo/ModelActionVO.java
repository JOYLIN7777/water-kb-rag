package com.joylin.waterkb.vo;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 模型配置维护操作结果。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ModelActionVO(String message, Long id, String name, String type,
                            Integer contextWindow, String result) {
}
