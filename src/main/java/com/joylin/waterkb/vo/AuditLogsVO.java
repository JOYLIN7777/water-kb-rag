package com.joylin.waterkb.vo;

import com.joylin.waterkb.vo.admin.AdminVO.AuditLogVO;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 审计日志出参。
 */
@Schema(description = "审计日志")
public record AuditLogsVO(
        @Schema(description = "租户") String tenant,
        @Schema(description = "可见范围") String scope,
        @Schema(description = "日志列表") List<AuditLogVO> logs) {
}
