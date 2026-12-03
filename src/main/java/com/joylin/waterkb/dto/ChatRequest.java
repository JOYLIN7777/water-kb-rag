package com.joylin.waterkb.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * 问答请求体。
 */
public record ChatRequest(

        @NotBlank(message = "sessionId 不能为空")
        String sessionId,

        @NotBlank(message = "question 不能为空")
        @Size(max = 2000, message = "问题长度不能超过 2000 字")
        String question,

        String parentId,

        Long modelId,

        /**
         * 本轮附带图片的 data URL（image/jpeg、image/png 等），仅用于多模态问答，不落库
         */
        List<String> images) {
}
