package com.joylin.waterkb.dto.admin;

import jakarta.validation.constraints.NotBlank;

/**
 * 新增或编辑权限节点请求体。
 */
public record PermNodeSaveDTO(
        String code,
        @NotBlank(message = "权限名称不能为空")
        String name,
        String type,
        String module,
        String desc,
        String parentCode,
        String routePath,
        Integer orderNum) {
}
