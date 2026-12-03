package com.joylin.waterkb.service;

import com.joylin.waterkb.common.exception.BizException;
import com.joylin.waterkb.mapper.PromptConfigMapper;
import com.joylin.waterkb.security.UserContext;
import com.joylin.waterkb.vo.PromptItemVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 提示词模板配置服务。
 */
@Service
public class PromptService {

    private static final Logger log = LoggerFactory.getLogger(PromptService.class);

    /**
     * 可编辑模板白名单。
     */
    private static final Map<String, String> EDITABLE = Map.of(
            "rag", "classpath:prompts/rag-system.st");

    private final PromptConfigMapper mapper;
    private final PromptTemplateLoader loader;
    private final ResourceLoader resourceLoader;

    public PromptService(PromptConfigMapper mapper, PromptTemplateLoader loader,
                         ResourceLoader resourceLoader) {
        this.mapper = mapper;
        this.loader = loader;
        this.resourceLoader = resourceLoader;
    }

    /**
     * 读取当前生效模板。
     */
    public Map<String, PromptItemVO> get() {
        Map<String, PromptItemVO> out = new LinkedHashMap<>();
        EDITABLE.forEach((key, location) -> {
            String content = null;
            try {
                content = mapper.findContent(location);
            } catch (Exception e) {
                log.warn("读取提示词配置失败：{}", location, e);
            }
            boolean customized = content != null && !content.isBlank();
            if (!customized) {
                content = readClasspath(location);
            }
            out.put(key, new PromptItemVO(content == null ? "" : content, customized, location));
        });
        return out;
    }

    /**
     * 保存模板。
     */
    public Map<String, Object> save(Map<String, String> body) {
        Map<String, Object> out = new LinkedHashMap<>();
        body.forEach((key, content) -> {
            String location = EDITABLE.get(key);
            if (location == null) {
                return;
            }
            mapper.upsert(location, content == null ? "" : content, UserContext.get().userId());
            loader.invalidate(location);
            out.put(key, "saved");
        });
        return out;
    }

    /**
     * 恢复内置默认。
     */
    public void reset(String key) {
        String location = EDITABLE.get(key);
        if (location == null) {
            throw BizException.badRequest("不支持的提示词：" + key);
        }
        mapper.upsert(location, "", UserContext.get().userId());
        loader.invalidate(location);
    }

    private String readClasspath(String location) {
        try {
            Resource resource = resourceLoader.getResource(location);
            try (InputStream in = resource.getInputStream()) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (Exception e) {
            log.warn("读取内置提示词失败：{}", location, e);
            return "";
        }
    }
}
