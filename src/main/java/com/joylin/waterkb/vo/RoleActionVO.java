package com.joylin.waterkb.vo;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 角色权限维护操作结果。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RoleActionVO(String message, String name, String role) {
}
