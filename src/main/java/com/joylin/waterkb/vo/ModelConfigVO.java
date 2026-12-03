package com.joylin.waterkb.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/**
 * 模型配置出参。
 */
@Schema(description = "模型配置")
public record ModelConfigVO(
        @Schema(description = "主键") Long id,
        @Schema(description = "展示名称") String name,
        @Schema(description = "模型类型") String type,
        @Schema(description = "接口地址") String baseUrl,
        @Schema(description = "脱敏后的接口密钥") String apiKey,
        @Schema(description = "模型标识") String model,
        @Schema(description = "向量维度") Integer dimensions,
        @Schema(description = "上下文窗口") Integer contextWindow,
        @Schema(description = "可选上下文窗口档位") String contextWindows,
        @Schema(description = "是否启用") boolean enabled,
        @Schema(description = "是否激活") boolean active,
        @Schema(description = "是否默认") boolean isDefault,
        @Schema(description = "创建时间") @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss") LocalDateTime createdAt,
        @Schema(description = "更新时间") @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss") LocalDateTime updatedAt) {
}
