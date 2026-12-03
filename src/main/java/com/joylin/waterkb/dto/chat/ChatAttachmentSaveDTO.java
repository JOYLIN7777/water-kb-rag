package com.joylin.waterkb.dto.chat;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 保存问答附件请求体。
 */
public record ChatAttachmentSaveDTO(
        @NotBlank(message = "sessionId 不能为空")
        String sessionId,
        String question,
        @Size(max = 6, message = "单轮最多附 6 张图片")
        List<String> images) {
}
