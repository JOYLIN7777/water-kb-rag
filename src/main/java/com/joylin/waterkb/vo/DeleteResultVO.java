package com.joylin.waterkb.vo;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 删除操作结果。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DeleteResultVO(String message, Boolean deleted) {
}
