package com.joylin.waterkb.service;

import com.joylin.waterkb.mapper.PromptConfigMapper;

import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Prompt 模板加载器：从 classpath 读取外置提示词模板并做占位符替换。
 */
@Component
public class PromptTemplateLoader {

    private final ResourceLoader resourceLoader;
    private final PromptConfigMapper promptConfigMapper;
    private final java.util.concurrent.ConcurrentHashMap<String, String> cache = new java.util.concurrent.ConcurrentHashMap<>();

    public PromptTemplateLoader(ResourceLoader resourceLoader,
                                PromptConfigMapper promptConfigMapper) {
        this.resourceLoader = resourceLoader;
        this.promptConfigMapper = promptConfigMapper;
    }

    /** 供后台保存后刷新缓存 */
    public void invalidate(String location) {
        cache.remove(location);
    }

    /**
     * 加载模板并替换占位符。后台配置优先于 classpath 默认值。
     */
    public String render(String location, Map<String, String> vars) {
        String template = cache.get(location);
        if (template == null) {
            // 后台配置的模板优先级最高；读取失败时退回 classpath，保证系统可用
            String fromDb = null;
            try { fromDb = promptConfigMapper.findContent(location); } catch (Exception ignored) { }
            if (fromDb != null && !fromDb.isBlank()) {
                template = fromDb;
            } else {
                Resource resource = resourceLoader.getResource(location);
                try (InputStream in = resource.getInputStream()) {
                    template = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                } catch (Exception e) {
                    throw new IllegalStateException("Prompt 模板加载失败：" + location, e);
                }
            }
            cache.putIfAbsent(location, template);
            template = cache.get(location);
        }
        for (Map.Entry<String, String> entry : vars.entrySet()) {
            template = template.replace("{" + entry.getKey() + "}", entry.getValue());
        }
        return template;
    }
}
