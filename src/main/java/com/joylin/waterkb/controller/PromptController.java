package com.joylin.waterkb.controller;

import com.joylin.waterkb.common.exception.BizException;
import com.joylin.waterkb.mapper.PromptConfigMapper;
import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.security.RequirePermission;
import com.joylin.waterkb.security.UserContext;
import com.joylin.waterkb.service.PromptTemplateLoader;
import com.joylin.waterkb.vo.OperationResultVO;
import com.joylin.waterkb.vo.PromptItemVO;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 系统提示词配置接口：后台读取/编辑 RAG 提示词，保存后立即生效。
 */
@RestController
@RequestMapping("/api/prompts")
public class PromptController {

    /** 可在后台编辑的提示词模板白名单 */
    private static final Map<String, String> EDITABLE = Map.of(
            "rag", "classpath:prompts/rag-system.st");

    private final PromptConfigMapper mapper;
    private final PromptTemplateLoader loader;
    private final ResourceLoader resourceLoader;

    public PromptController(PromptConfigMapper mapper, PromptTemplateLoader loader,
                            ResourceLoader resourceLoader) {
        this.mapper = mapper;
        this.loader = loader;
        this.resourceLoader = resourceLoader;
    }

    /** 读取当前生效模板：后台配置优先，未配置则返回内置默认值 */
    @GetMapping
    @RequirePermission(Permission.ADMIN_ACCESS)
    public Map<String, PromptItemVO> get() {
        Map<String, PromptItemVO> out = new LinkedHashMap<>();
        EDITABLE.forEach((key, location) -> {
            String content = null;
            try { content = mapper.findContent(location); } catch (Exception ignored) { }
            boolean customized = content != null && !content.isBlank();
            if (!customized) content = readClasspath(location);
            out.put(key, new PromptItemVO(content == null ? "" : content, customized, location));
        });
        return out;
    }

    /** 保存模板；传空内容表示恢复内置默认 */
    @PutMapping
    @RequirePermission(Permission.ADMIN_ACCESS)
    public Map<String, Object> save(@RequestBody Map<String, String> body) {
        Map<String, Object> out = new LinkedHashMap<>();
        body.forEach((key, content) -> {
            String location = EDITABLE.get(key);
            if (location == null) return;
            mapper.upsert(location, content == null ? "" : content, UserContext.get().userId());
            loader.invalidate(location);
            out.put(key, "saved");
        });
        return out;
    }

    /** 恢复内置默认：删除后台配置 */
    @PutMapping("/reset")
    @RequirePermission(Permission.ADMIN_ACCESS)
    public OperationResultVO reset(@RequestBody Map<String, String> body) {
        String key = body.get("key");
        String location = EDITABLE.get(key);
        if (location == null) throw BizException.badRequest("不支持的提示词：" + key);
        mapper.upsert(location, "", UserContext.get().userId());
        loader.invalidate(location);
        return new OperationResultVO("已恢复内置默认");
    }

    private String readClasspath(String location) {
        try {
            Resource resource = resourceLoader.getResource(location);
            try (InputStream in = resource.getInputStream()) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (Exception e) {
            return "";
        }
    }
}
