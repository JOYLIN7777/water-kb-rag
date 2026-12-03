package com.joylin.waterkb.vo;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 文档维护操作结果。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DocActionVO(String message, Integer deletedChunks, String fileName) {
}
