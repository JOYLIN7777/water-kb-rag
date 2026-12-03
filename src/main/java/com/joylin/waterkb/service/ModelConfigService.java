package com.joylin.waterkb.service;

import com.joylin.waterkb.common.exception.BizException;
import com.joylin.waterkb.dto.ContextWindowUpdateDTO;
import com.joylin.waterkb.mapper.ModelConfigRepository;
import com.joylin.waterkb.model.ModelConfig;
import com.joylin.waterkb.vo.ModelActionVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 模型配置业务服务。
 */
@Service
public class ModelConfigService {

    private final ModelConfigRepository repository;
    private final ModelRegistry registry;

    public ModelConfigService(ModelConfigRepository repository, ModelRegistry registry) {
        this.repository = repository;
        this.registry = registry;
    }

    /**
     * 模型配置列表。
     */
    public List<ModelConfig> list() {
        return repository.findAll().stream().map(ModelConfigService::masked).toList();
    }

    /**
     * 模型配置详情。
     */
    public ModelConfig get(long id) {
        ModelConfig c = repository.findById(id);
        if (c == null) {
            throw BizException.notFound("模型配置不存在：" + id);
        }
        return masked(c);
    }

    /**
     * 新增模型配置。
     */
    public ModelActionVO create(ModelConfig body) {
        validate(body);
        repository.insert(body.getName(), body.getType(), body.getBaseUrl(), body.getApiKey(),
                body.getModel(), body.getDimensions(), false, body.getContextWindow(), body.getContextWindows());
        return new ModelActionVO("模型配置已创建", null, body.getName(), null, null, null);
    }

    /**
     * 修改模型配置。
     */
    @Transactional
    public ModelActionVO update(long id, ModelConfig body) {
        validate(body);
        if (repository.update(id, body.getName(), body.getType(), body.getBaseUrl(), body.getApiKey(),
                body.getModel(), body.getDimensions(), body.isEnabled(), body.getContextWindow(),
                body.getContextWindows()) == 0) {
            throw BizException.notFound("模型配置不存在：" + id);
        }
        ModelConfig current = repository.findById(id);
        if (current != null && current.isActive()) {
            if (!current.isEnabled()) {
                repository.deactivate(id);
            }
            registry.invalidate();
        }
        return new ModelActionVO("模型配置已更新", id, null, null, null, null);
    }

    /**
     * 删除模型配置。
     */
    public ModelActionVO delete(long id) {
        ModelConfig c = repository.findById(id);
        if (c == null) {
            throw BizException.notFound("模型配置不存在：" + id);
        }
        if (c.isActive()) {
            throw BizException.conflict("不能删除正在使用的模型，请先激活其他配置");
        }
        repository.delete(id);
        return new ModelActionVO("已删除", id, null, null, null, null);
    }

    /**
     * 更新上下文窗口。
     */
    public ModelActionVO updateContextWindow(long id, ContextWindowUpdateDTO body) {
        if (repository.updateContextWindow(id, body.contextWindow()) == 0) {
            throw BizException.notFound("模型配置不存在：" + id);
        }
        registry.invalidate();
        return new ModelActionVO("上下文窗口已更新", null, null, null, body.contextWindow(), null);
    }

    /**
     * 激活模型配置。
     */
    public ModelActionVO activate(long id) {
        ModelConfig c = repository.findById(id);
        if (c == null) {
            throw BizException.notFound("模型配置不存在：" + id);
        }
        if (!c.isEnabled()) {
            throw BizException.conflict("该配置已禁用，无法激活");
        }
        registry.validateBeforeActivate(c);
        if (repository.activate(id) == 0) {
            throw BizException.notFound("激活失败：" + id);
        }
        registry.invalidate();
        return new ModelActionVO("已激活：" + c.getName(), null, null, c.getType(), null, null);
    }

    /**
     * 设为全局默认。
     */
    public ModelActionVO setDefault(long id) {
        ModelConfig c = repository.findById(id);
        if (c == null) {
            throw BizException.notFound("模型配置不存在：" + id);
        }
        if (!c.isEnabled()) {
            throw BizException.conflict("已禁用的模型不能设为默认");
        }
        if (repository.setDefault(id) == 0) {
            throw BizException.notFound("设置失败：" + id);
        }
        registry.invalidate();
        return new ModelActionVO("已设为全局默认：" + c.getName(), id, null, null, null, null);
    }

    /**
     * 取消激活。
     */
    public ModelActionVO deactivate(long id) {
        ModelConfig c = repository.findById(id);
        if (c == null) {
            throw BizException.notFound("模型配置不存在：" + id);
        }
        if (repository.deactivate(id) == 0) {
            throw BizException.notFound("取消激活失败：" + id);
        }
        registry.invalidate();
        return new ModelActionVO("已取消激活：" + c.getName(), null, null, c.getType(), null, null);
    }

    /**
     * 新增前的连通性测试。
     */
    public ModelActionVO testDraft(ModelConfig body) {
        validate(body);
        String result = registry.test(body);
        return new ModelActionVO(null, null, body.getName(), body.getType(), null,
                result == null ? "测试失败" : result);
    }

    /**
     * 已存配置的连通性测试。
     */
    public ModelActionVO test(long id) {
        ModelConfig c = repository.findById(id);
        if (c == null) {
            throw BizException.notFound("模型配置不存在：" + id);
        }
        String result = registry.test(c);
        if (result != null && result.startsWith("OK")) {
            registry.markSuccess(id);
        } else {
            registry.markFailure(id);
        }
        return new ModelActionVO(null, null, c.getName(), c.getType(), null, result);
    }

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

    private void validate(ModelConfig c) {
        if (c.getName() == null || c.getName().isBlank()) {
            throw BizException.badRequest("名称不能为空");
        }
        if (!"CHAT".equalsIgnoreCase(c.getType()) && !"EMBEDDING".equalsIgnoreCase(c.getType())) {
            throw BizException.badRequest("type 只能是 CHAT 或 EMBEDDING");
        }
        if (c.getBaseUrl() == null || !c.getBaseUrl().startsWith("http")) {
            throw BizException.badRequest("base-url 必须以 http:// 或 https:// 开头");
        }
        if (c.getModel() == null || c.getModel().isBlank()) {
            throw BizException.badRequest("模型名不能为空");
        }
        if ("EMBEDDING".equalsIgnoreCase(c.getType()) && c.getDimensions() == null) {
            throw BizException.badRequest("EMBEDDING 配置必须填写维度");
        }
    }
}
