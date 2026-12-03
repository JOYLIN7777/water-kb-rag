package com.joylin.waterkb.dto.admin;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 管理员重置账号密码请求体。
 */
public record PasswordResetDTO(
        @NotBlank(message = "新密码不能为空")
        @Size(min = 8, message = "新密码至少 8 位")
        String password,
        Boolean encrypted) {
}
