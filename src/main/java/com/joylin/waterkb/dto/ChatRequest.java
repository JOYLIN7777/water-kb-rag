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
        List<String> images,

        /**
         * 本轮附带图片的文件名（与 images 一一对应，按输入框中的先后顺序）。
         * 落库到消息节点，刷新后聊天框按它显示与输入框一致的文件名、并按数量精确取回附件。
         */
        @Size(max = 16, message = "最多附带 16 张图片")
        List<String> imageNames,

        /**
         * 输入框原样内容（含图片位置占位符 \uE000），仅用于落库后按原位置还原图片，
         * 不参与检索与提示词（拼接历史时会过滤占位符）。为空时退回 question。
         */
        @Size(max = 2200, message = "问题长度不能超过 2000 字")
        String displayQuestion) {
}
