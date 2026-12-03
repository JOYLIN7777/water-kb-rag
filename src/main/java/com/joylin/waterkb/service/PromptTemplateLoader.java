package com.joylin.waterkb.service;

import com.joylin.waterkb.mapper.PromptConfigMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 提示词模板加载器。
 */
@Component
public class PromptTemplateLoader {

    private static final Logger log = LoggerFactory.getLogger(PromptTemplateLoader.class);

    private final ResourceLoader resourceLoader;
    private final PromptConfigMapper promptConfigMapper;
    private final ConcurrentHashMap<String, String> cache = new ConcurrentHashMap<>();

    public PromptTemplateLoader(ResourceLoader resourceLoader,
                                PromptConfigMapper promptConfigMapper) {
        this.resourceLoader = resourceLoader;
        this.promptConfigMapper = promptConfigMapper;
    }

    /**
     * 刷新模板缓存。
     */
    public void invalidate(String location) {
        cache.remove(location);
    }

    /**
     * 加载并渲染模板。
     */
    public String render(String location, Map<String, String> vars) {
        String template = cache.get(location);
        if (template == null) {
            String fromDb = null;
            try {
                fromDb = promptConfigMapper.findContent(location);
            } catch (Exception e) {
                log.warn("读取后台提示词配置失败：{}", location, e);
            }
            if (fromDb != null && !fromDb.isBlank()) {
                template = fromDb;
            } else {
                Resource resource = resourceLoader.getResource(location);
                try (InputStream in = resource.getInputStream()) {
                    template = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                } catch (Exception e) {
                    throw new IllegalStateException("Prompt模板加载失败：" + location, e);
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
