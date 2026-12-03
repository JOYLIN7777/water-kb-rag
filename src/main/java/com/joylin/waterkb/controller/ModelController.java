package com.joylin.waterkb.controller;

import com.joylin.waterkb.dto.ContextWindowUpdateDTO;
import com.joylin.waterkb.dto.ModelConfigSaveDTO;
import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.security.RequirePermission;
import com.joylin.waterkb.service.ModelConfigService;
import com.joylin.waterkb.vo.ModelActionVO;
import com.joylin.waterkb.vo.ModelConfigVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import io.swagger.v3.oas.annotations.Operation;

/**
 * 模型配置管理接口。
 */
@RestController
@RequestMapping("/api/models")
@RequirePermission(Permission.MODEL_READ)
public class ModelController {

    private final ModelConfigService models;

    public ModelController(ModelConfigService models) {
        this.models = models;
    }

    /**
     * 模型配置列表。
     */
    @Operation(summary = "模型配置列表。")
    @GetMapping
    public List<ModelConfigVO> list() {
        return models.list();
    }

    /**
     * 模型配置详情。
     */
    @Operation(summary = "模型配置详情。")
    @GetMapping("/{id}")
    public ModelConfigVO get(@PathVariable long id) {
        return models.get(id);
    }

    /**
     * 新增模型配置。
     */
    @Operation(summary = "新增模型配置。")
    @PostMapping
    @RequirePermission(Permission.MODEL_WRITE)
    public ModelActionVO create(@RequestBody ModelConfigSaveDTO body) {
        return models.create(body);
    }

    /**
     * 修改模型配置。
     */
    @Operation(summary = "修改模型配置。")
    @PutMapping("/{id}")
    @RequirePermission(Permission.MODEL_WRITE)
    public ModelActionVO update(@PathVariable long id, @RequestBody ModelConfigSaveDTO body) {
        return models.update(id, body);
    }

    /**
     * 删除模型配置。
     */
    @Operation(summary = "删除模型配置。")
    @DeleteMapping("/{id}")
    @RequirePermission(Permission.MODEL_WRITE)
    public ModelActionVO delete(@PathVariable long id) {
        return models.delete(id);
    }

    /**
     * 更新上下文窗口。
     */
    @Operation(summary = "更新上下文窗口。")
    @PutMapping("/{id}/context-window")
    @RequirePermission(Permission.MODEL_WRITE)
    public ModelActionVO updateContextWindow(@PathVariable long id,
                                             @Valid @RequestBody ContextWindowUpdateDTO body) {
        return models.updateContextWindow(id, body);
    }

    /**
     * 激活模型配置。
     */
    @Operation(summary = "激活模型配置。")
    @PostMapping("/{id}/activate")
    @RequirePermission(Permission.MODEL_WRITE)
    public ModelActionVO activate(@PathVariable long id) {
        return models.activate(id);
    }

    /**
     * 设为全局默认。
     */
    @Operation(summary = "设为全局默认。")
    @PostMapping("/{id}/set-default")
    @RequirePermission(Permission.MODEL_WRITE)
    public ModelActionVO setDefault(@PathVariable long id) {
        return models.setDefault(id);
    }

    /**
     * 取消激活。
     */
    @Operation(summary = "取消激活。")
    @PostMapping("/{id}/deactivate")
    @RequirePermission(Permission.MODEL_WRITE)
    public ModelActionVO deactivate(@PathVariable long id) {
        return models.deactivate(id);
    }

    /**
     * 新增前连通性测试。
     */
    @Operation(summary = "新增前连通性测试。")
    @PostMapping("/test")
    @RequirePermission(Permission.MODEL_WRITE)
    public ModelActionVO testDraft(@RequestBody ModelConfigSaveDTO body) {
        return models.testDraft(body);
    }

    /**
     * 连通性测试。
     */
    @Operation(summary = "连通性测试。")
    @PostMapping("/{id}/test")
    @RequirePermission(Permission.MODEL_WRITE)
    public ModelActionVO test(@PathVariable long id) {
        return models.test(id);
    }
}
