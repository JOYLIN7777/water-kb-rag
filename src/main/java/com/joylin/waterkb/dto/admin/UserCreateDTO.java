package com.joylin.waterkb.dto.admin;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 新增账号请求体。
 */
public record UserCreateDTO(
        @NotBlank(message = "登录账号不能为空")
        @Pattern(regexp = "^[a-zA-Z0-9_-]{2,32}$", message = "登录账号只能用 2-32 位英文字母、数字、下划线或短横线")
        String username,
        @NotBlank(message = "初始密码不能为空")
        @Size(min = 8, message = "初始密码至少 8 位")
        String password,
        Boolean encrypted,
        @NotBlank(message = "显示名称不能为空")
        String displayName,
        @NotBlank(message = "所属组织不能为空")
        String tenant,
        @NotNull(message = "角色组不能为空")
        @JsonFormat(with = JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
        List<String> groups,
        Boolean enabled,
        String gender,
        @Pattern(regexp = "^$|^\\d{11}$", message = "手机号必须是 11 位数字")
        String phone) {
}
