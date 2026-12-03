package com.joylin.waterkb.dto.admin;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 新建组织请求体。
 */
public record OrgCreateDTO(
        @NotBlank(message = "组织名称不能为空")
        @Size(min = 2, max = 20, message = "组织名称需 2-20 个字")
        String name,
        String key,
        String parentKey) {
}
