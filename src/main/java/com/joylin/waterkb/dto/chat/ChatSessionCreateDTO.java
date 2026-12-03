package com.joylin.waterkb.dto.chat;

import jakarta.validation.constraints.NotBlank;

/**
 * 新建会话请求体。
 */
public record ChatSessionCreateDTO(
        @NotBlank(message = "sessionId 不能为空")
        String sessionId,
        String title) {
}
