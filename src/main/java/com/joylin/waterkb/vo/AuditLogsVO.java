package com.joylin.waterkb.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.Map;

/**
 * 审计日志出参。
 */
@Schema(description = "审计日志")
public record AuditLogsVO(
        @Schema(description = "租户") String tenant,
        @Schema(description = "可见范围") String scope,
        @Schema(description = "日志列表") List<Map<String, Object>> logs) {
}
