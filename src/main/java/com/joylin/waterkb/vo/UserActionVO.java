package com.joylin.waterkb.vo;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 账号维护操作结果。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record UserActionVO(String message, String username) {
}
