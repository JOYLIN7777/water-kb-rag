package com.joylin.waterkb.dto.admin;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.util.List;

/**
 * 编辑账号请求体。
 */
public record UserUpdateDTO(
        @NotBlank(message = "显示名称不能为空")
        String displayName,
        @NotBlank(message = "所属组织不能为空")
        String tenant,
        @NotNull(message = "角色组不能为空")
        @JsonFormat(with = JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
        List<String> groups,
        @NotNull(message = "启用状态不能为空")
        Boolean enabled,
        String gender,
        @Pattern(regexp = "^$|^\\d{11}$", message = "手机号必须是 11 位数字")
        String phone,
        String avatar) {
}
