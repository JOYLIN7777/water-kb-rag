package com.joylin.waterkb.dto.admin;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * 保存角色权限请求体。
 */
public record RolePermissionSaveDTO(
        @NotNull(message = "权限清单不能为空")
        @JsonFormat(with = JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
        List<String> permissions,
        String roleName) {
}
