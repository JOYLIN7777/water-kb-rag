package com.joylin.waterkb.vo;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 会话维护操作结果。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ChatSessionActionVO(String message, Boolean ok, String sessionId,
                                  Boolean removed, Boolean cleared) {
}
