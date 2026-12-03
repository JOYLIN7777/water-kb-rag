package com.joylin.waterkb.controller;

import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.security.RequirePermission;
import com.joylin.waterkb.service.PromptService;
import com.joylin.waterkb.vo.OperationResultVO;
import com.joylin.waterkb.vo.PromptItemVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import io.swagger.v3.oas.annotations.Operation;

/**
 * 提示词配置接口。
 */
@RestController
@RequestMapping("/api/prompts")
public class PromptController {

    private final PromptService prompts;

    public PromptController(PromptService prompts) {
        this.prompts = prompts;
    }

    /**
     * 读取提示词配置。
     */
    @Operation(summary = "读取提示词配置。")
    @GetMapping
    @RequirePermission(Permission.ADMIN_ACCESS)
    public Map<String, PromptItemVO> get() {
        return prompts.get();
    }

    /**
     * 保存提示词配置。
     */
    @Operation(summary = "保存提示词配置。")
    @PutMapping
    @RequirePermission(Permission.ADMIN_ACCESS)
    public OperationResultVO save(@RequestBody Map<String, String> body) {
        prompts.save(body);
        return new OperationResultVO("已保存");
    }

    /**
     * 恢复内置默认。
     */
    @Operation(summary = "恢复内置默认。")
    @PutMapping("/reset")
    @RequirePermission(Permission.ADMIN_ACCESS)
    public OperationResultVO reset(@RequestBody Map<String, String> body) {
        prompts.reset(body.get("key"));
        return new OperationResultVO("已恢复内置默认");
    }
}
