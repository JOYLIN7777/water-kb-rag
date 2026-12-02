package com.joylin.waterkb.controller;

import com.joylin.waterkb.model.ModelConfig;
import com.joylin.waterkb.vo.MessageVO;
import com.joylin.waterkb.mapper.ModelConfigRepository;
import com.joylin.waterkb.service.ModelRegistry;
import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.security.RequirePermission;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 模型配置管理接口（作品集重点：模型可插拔、数据出域可控的落地证据）。
 *
 * 端点：
 * GET    /api/models              列表（API Key 脱敏）
 * GET    /api/models/{id}         详情（API Key 脱敏）
 * POST   /api/models              新增
 * PUT    /api/models/{id}         修改（API Key 传空表示保持原值）
 * DELETE /api/models/{id}         删除
 * POST   /api/models/{id}/activate 激活（EMBEDDING 校验维度兼容）
 * POST   /api/models/{id}/test     连通性测试（真实调用并计时）
 */
@RestController
@RequestMapping("/api/models")
@RequirePermission(Permission.MODEL_READ)
public class ModelController {

    private final ModelConfigRepository repository;
    private final ModelRegistry registry;

    public ModelController(ModelConfigRepository repository, ModelRegistry registry) {
        this.repository = repository;
        this.registry = registry;
    }

    @GetMapping
    public List<ModelConfig> list() {
        return repository.findAll().stream().map(ModelController::masked).toList();
    }

    @GetMapping("/{id}")
    public ResponseEntity<ModelConfig> get(@PathVariable long id) {
        ModelConfig c = repository.findById(id);
        return c == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(masked(c));
    }

    /**

     * 脱敏副本：API Key 只回显前 4 后 4，绝不把明文发到前端

     */
    private static ModelConfig masked(ModelConfig src) {
        ModelConfig c = new ModelConfig();
        c.setId(src.getId());
        c.setName(src.getName());
        c.setType(src.getType());
        c.setBaseUrl(src.getBaseUrl());
        c.setApiKey(src.maskedKey());
        c.setModel(src.getModel());
        c.setDimensions(src.getDimensions());
        c.setContextWindow(src.getContextWindow());
        c.setContextWindows(src.getContextWindows());
        c.setEnabled(src.isEnabled());
        c.setActive(src.isActive());
        c.setDefault(src.isDefault());
        c.setCreatedAt(src.getCreatedAt());
        c.setUpdatedAt(src.getUpdatedAt());
        return c;
    }

    @PostMapping
    @RequirePermission(Permission.MODEL_WRITE)
    public MessageVO create(@RequestBody ModelConfig body) {
        validate(body);
        repository.insert(body.getName(), body.getType(), body.getBaseUrl(), body.getApiKey(),
                body.getModel(), body.getDimensions(), false, body.getContextWindow(), body.getContextWindows());
        return new MessageVO("模型配置已创建", null, null, null, body.getName(), null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    @PutMapping("/{id}")
    @RequirePermission(Permission.MODEL_WRITE)
    public MessageVO update(@PathVariable long id, @RequestBody ModelConfig body) {
        validate(body);
        if (repository.update(id, body.getName(), body.getType(), body.getBaseUrl(), body.getApiKey(),
                body.getModel(), body.getDimensions(), body.isEnabled(), body.getContextWindow(), body.getContextWindows()) == 0) {
            throw new IllegalArgumentException("模型配置不存在：" + id);
        }
        // 改的是激活配置 → 缓存与代理一起刷新；如果顺手禁用了它，必须同时取消激活，
        // 否则外面列表仍显示「使用中」，代理还在调一个禁用模型。
        ModelConfig current = repository.findById(id);
        if (current != null && current.isActive()) {
            if (!current.isEnabled()) repository.deactivate(id);
            registry.invalidate();
        }
        return new MessageVO("模型配置已更新", null, id, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    @DeleteMapping("/{id}")
    @RequirePermission(Permission.MODEL_WRITE)
    public MessageVO delete(@PathVariable long id) {
        ModelConfig c = repository.findById(id);
        if (c == null) throw new IllegalArgumentException("模型配置不存在：" + id);
        if (c.isActive()) throw new IllegalArgumentException("不能删除正在使用的模型，请先激活其他配置");
        repository.delete(id);
        return new MessageVO("已删除", null, id, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    /**

     * 激活：维度校验 → 更新 active → 清缓存 + 换代理

     */
    /**
     * 只更新对话模型的上下文窗口，供问答页悬浮卡片直接调整。
     */
    @PutMapping("/{id}/context-window")
    @RequirePermission(Permission.MODEL_WRITE)
    public MessageVO updateContextWindow(@PathVariable long id,
                                                   @RequestBody Map<String, Object> body) {
        Object raw = body.get("contextWindow");
        Integer window = raw instanceof Number n ? n.intValue()
                : raw == null ? null : Integer.parseInt(String.valueOf(raw));
        if (repository.updateContextWindow(id, window) == 0) {
            throw new IllegalArgumentException("模型配置不存在：" + id);
        }
        registry.invalidate();
        return new MessageVO("上下文窗口已更新", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, window, null, null, null, null);
    }

    @PostMapping("/{id}/activate")
    @RequirePermission(Permission.MODEL_WRITE)
    public MessageVO activate(@PathVariable long id) {
        ModelConfig c = repository.findById(id);
        if (c == null) throw new IllegalArgumentException("模型配置不存在：" + id);
        if (!c.isEnabled()) throw new IllegalArgumentException("该配置已禁用，无法激活");
        registry.validateBeforeActivate(c);
        if (repository.activate(id) == 0) throw new IllegalArgumentException("激活失败：" + id);
        registry.invalidate();
        return new MessageVO("已激活：" + c.getName(), null, null, null, null, null, c.getType(), null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    /**

     * 设为全局默认：所有未显式选模型的用户都用这个

     */
    @PostMapping("/{id}/set-default")
    @RequirePermission(Permission.MODEL_WRITE)
    public MessageVO setDefault(@PathVariable long id) {
        ModelConfig c = repository.findById(id);
        if (c == null) throw new IllegalArgumentException("模型配置不存在：" + id);
        if (!c.isEnabled()) throw new IllegalArgumentException("已禁用的模型不能设为默认");
        if (repository.setDefault(id) == 0) throw new IllegalArgumentException("设置失败：" + id);
        registry.invalidate();
        return new MessageVO("已设为全局默认：" + c.getName(), null, id, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    /**

     * 取消激活：只改 active、保留 enabled，清缓存并让代理回落其它激活配置

     */
    @PostMapping("/{id}/deactivate")
    @RequirePermission(Permission.MODEL_WRITE)
    public MessageVO deactivate(@PathVariable long id) {
        ModelConfig c = repository.findById(id);
        if (c == null) throw new IllegalArgumentException("模型配置不存在：" + id);
        if (repository.deactivate(id) == 0) throw new IllegalArgumentException("取消激活失败：" + id);
        registry.invalidate();
        return new MessageVO("已取消激活：" + c.getName(), null, null, null, null, null, c.getType(), null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    /**

     * 连通性测试：真实调用模型端点，返回耗时与错误

     */
    /**
     * 新增前的连通性测试：用表单临时配置直连模型，不落库。
     */
    @PostMapping("/test")
    @RequirePermission(Permission.MODEL_WRITE)
    public MessageVO testDraft(@RequestBody ModelConfig body) {
        validate(body);
        String result = registry.test(body);
        return new MessageVO(null, null, null, null, body.getName(), null, body.getType(), null, null, null, null, null, null, null, null, null, null, null, result == null ? "测试失败" : result, null, null, null);
    }

    @PostMapping("/{id}/test")
    @RequirePermission(Permission.MODEL_WRITE)
    public MessageVO test(@PathVariable long id) {
        ModelConfig c = repository.findById(id);
        if (c == null) throw new IllegalArgumentException("模型配置不存在：" + id);
        String result = registry.test(c);
        // 测试成功即解除跳过；测试失败立即标记，后续提问直接走其它可用模型
        if (result != null && result.startsWith("OK")) registry.markSuccess(id);
        else registry.markFailure(id);
        return new MessageVO(null, null, null, null, c.getName(), null, c.getType(), null, null, null, null, null, null, null, null, null, null, null, result, null, null, null);
    }

    private void validate(ModelConfig c) {
        if (c.getName() == null || c.getName().isBlank()) throw new IllegalArgumentException("名称不能为空");
        if (!"CHAT".equalsIgnoreCase(c.getType()) && !"EMBEDDING".equalsIgnoreCase(c.getType())) {
            throw new IllegalArgumentException("type 只能是 CHAT 或 EMBEDDING");
        }
        if (c.getBaseUrl() == null || !c.getBaseUrl().startsWith("http")) {
            throw new IllegalArgumentException("base-url 必须以 http:// 或 https:// 开头");
        }
        if (c.getModel() == null || c.getModel().isBlank()) throw new IllegalArgumentException("模型名不能为空");
        if ("EMBEDDING".equalsIgnoreCase(c.getType()) && c.getDimensions() == null) {
            throw new IllegalArgumentException("EMBEDDING 配置必须填写维度");
        }
    }
}
