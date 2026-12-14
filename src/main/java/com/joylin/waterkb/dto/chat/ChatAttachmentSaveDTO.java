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
        /**
         * 本轮图片 data URL。上限必须与前端 MAX_IMAGES 一致：之前这里写死 6，
         * 而输入框允许 16 张，选超过 6 张时整批附件直接 400，刷新后图片就丢了。
         */
        @Size(max = 16, message = "单轮最多附 16 张图片")
        List<String> images) {
}
