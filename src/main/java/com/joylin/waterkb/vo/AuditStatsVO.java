package com.joylin.waterkb.vo;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 审计统计出参。
 */
@Schema(description = "审计统计")
public record AuditStatsVO(
        @Schema(description = "租户") String tenant,
        @Schema(description = "可见范围") String scope,
        @Schema(description = "总条数") Long total,
        @Schema(description = "拒绝条数") Long denied,
        @Schema(description = "异常条数") Long errors) {
}
