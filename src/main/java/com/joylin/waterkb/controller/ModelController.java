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

    @GetMapping
    public List<ModelConfigVO> list() {
        return models.list();
    }

    @GetMapping("/{id}")
    public ModelConfigVO get(@PathVariable long id) {
        return models.get(id);
    }

    @PostMapping
    @RequirePermission(Permission.MODEL_WRITE)
    public ModelActionVO create(@RequestBody ModelConfigSaveDTO body) {
        return models.create(body);
    }

    @PutMapping("/{id}")
    @RequirePermission(Permission.MODEL_WRITE)
    public ModelActionVO update(@PathVariable long id, @RequestBody ModelConfigSaveDTO body) {
        return models.update(id, body);
    }

    @DeleteMapping("/{id}")
    @RequirePermission(Permission.MODEL_WRITE)
    public ModelActionVO delete(@PathVariable long id) {
        return models.delete(id);
    }

    @PutMapping("/{id}/context-window")
    @RequirePermission(Permission.MODEL_WRITE)
    public ModelActionVO updateContextWindow(@PathVariable long id,
                                             @Valid @RequestBody ContextWindowUpdateDTO body) {
        return models.updateContextWindow(id, body);
    }

    @PostMapping("/{id}/activate")
    @RequirePermission(Permission.MODEL_WRITE)
    public ModelActionVO activate(@PathVariable long id) {
        return models.activate(id);
    }

    @PostMapping("/{id}/set-default")
    @RequirePermission(Permission.MODEL_WRITE)
    public ModelActionVO setDefault(@PathVariable long id) {
        return models.setDefault(id);
    }

    @PostMapping("/{id}/deactivate")
    @RequirePermission(Permission.MODEL_WRITE)
    public ModelActionVO deactivate(@PathVariable long id) {
        return models.deactivate(id);
    }

    @PostMapping("/test")
    @RequirePermission(Permission.MODEL_WRITE)
    public ModelActionVO testDraft(@RequestBody ModelConfigSaveDTO body) {
        return models.testDraft(body);
    }

    @PostMapping("/{id}/test")
    @RequirePermission(Permission.MODEL_WRITE)
    public ModelActionVO test(@PathVariable long id) {
        return models.test(id);
    }
}
