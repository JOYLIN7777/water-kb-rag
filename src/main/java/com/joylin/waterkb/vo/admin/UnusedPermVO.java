package com.joylin.waterkb.vo.admin;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * 未登记权限码出参。
 */
@Schema(description = "未登记权限码")
public record UnusedPermVO(
        @Schema(description = "权限码") String code,
        @Schema(description = "建议名称") String name,
        @Schema(description = "代码中出现的位置") List<String> sources) {
}
