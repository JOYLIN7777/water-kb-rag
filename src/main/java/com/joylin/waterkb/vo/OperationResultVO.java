package com.joylin.waterkb.vo;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 仅含提示文案的操作结果。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OperationResultVO(String message) {
}
