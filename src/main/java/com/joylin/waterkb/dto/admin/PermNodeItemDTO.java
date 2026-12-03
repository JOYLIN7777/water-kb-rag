package com.joylin.waterkb.dto.admin;

/**
 * 权限节点清单项。
 */
public record PermNodeItemDTO(String code, String name, String type, String module, String desc,
                              String parentCode, String routePath, Integer orderNum, String icon) {
}
