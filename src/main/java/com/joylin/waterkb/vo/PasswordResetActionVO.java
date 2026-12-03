package com.joylin.waterkb.vo;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 密码重置申请处理结果。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PasswordResetActionVO(String message, String code, Integer ttlMinutes) {
}
