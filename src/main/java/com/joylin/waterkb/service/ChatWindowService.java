package com.joylin.waterkb.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.joylin.waterkb.mapper.ModelConfigRepository;
import com.joylin.waterkb.mapper.UserPreferenceStore;
import com.joylin.waterkb.model.ModelConfig;
import com.joylin.waterkb.vo.ContextWindowVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 上下文窗口偏好服务：按「用户 + 模型」隔离，互不影响。
 */
@Service
public class ChatWindowService {

    private static final Logger log = LoggerFactory.getLogger(ChatWindowService.class);

    /**
     * 模型未配置档位时的兜底档位。
     */
    private static final List<Integer> FALLBACK_WINDOWS =
            List.of(32000, 64000, 128000, 256000, 512000, 960000);

    private final ModelConfigRepository modelConfigRepository;
    private final UserPreferenceStore userPreferenceStore;
    private final ObjectMapper objectMapper;

    public ChatWindowService(ModelConfigRepository modelConfigRepository,
                             UserPreferenceStore userPreferenceStore,
                             ObjectMapper objectMapper) {
        this.modelConfigRepository = modelConfigRepository;
        this.userPreferenceStore = userPreferenceStore;
        this.objectMapper = objectMapper;
    }

    /**
     * 取本次对话生效的上下文窗口：该用户在该模型下的偏好，未设置则用模型自身默认值。
     */
    public int resolveWindowTokens(Long modelId) {
        ModelConfig config = resolveConfig(modelId);
        List<Integer> allowed = allowedOf(config);
        try {
            Integer pref = userPreferenceStore.getContextWindowForCurrentUser(modelId);
            if (pref != null && pref > 0 && (allowed.isEmpty() || allowed.contains(pref))) {
                return pref;
            }
        } catch (Exception e) {
            log.warn("读取窗口偏好失败：{}", e.getMessage());
        }
        return defaultOf(config);
    }

    /**
     * 指定模型下当前用户的窗口偏好及可选档位。
     */
    public ContextWindowVO myContextWindow(Long modelId) {
        ModelConfig config = resolveConfig(modelId);
        List<Integer> allowed = allowedOf(config);
        if (allowed.isEmpty()) {
            allowed = FALLBACK_WINDOWS;
        }
        Integer pref = null;
        try {
            pref = userPreferenceStore.getContextWindowForCurrentUser(modelId);
        } catch (Exception e) {
            log.warn("读取窗口偏好失败：{}", e.getMessage());
        }
        boolean hasPref = pref != null && pref > 0 && allowed.contains(pref);
        return new ContextWindowVO(hasPref ? pref : defaultOf(config), allowed, !hasPref);
    }

    /**
     * 保存当前用户在指定模型下的窗口偏好；档位必须是该模型允许的值。
     */
    public boolean saveMyContextWindow(Long modelId, int window) {
        ModelConfig config = resolveConfig(modelId);
        if (!allowedOf(config).contains(window)) {
            return false;
        }
        userPreferenceStore.saveContextWindowForCurrentUser(modelId, window);
        return true;
    }

    /**
     * 解析模型配置：null 表示当前激活模型。
     */
    private ModelConfig resolveConfig(Long modelId) {
        try {
            return modelId == null
                    ? modelConfigRepository.findActive("CHAT")
                    : modelConfigRepository.findById(modelId);
        } catch (Exception e) {
            log.warn("读取模型配置失败：{}", e.getMessage());
            return null;
        }
    }

    /**
     * 该模型允许的窗口档位。
     */
    private List<Integer> allowedOf(ModelConfig config) {
        return config == null ? List.of() : parseWindowOptions(config.getContextWindows());
    }

    /**
     * 该模型未设置偏好时的默认窗口：优先模型自身配置，缺失才回落到系统默认。
     */
    private int defaultOf(ModelConfig config) {
        int own = config == null || config.getContextWindow() == null ? 0 : config.getContextWindow();
        return own > 0 ? own : UserPreferenceStore.DEFAULT_CONTEXT_WINDOW;
    }

    /**
     * 解析可选窗口档位。
     */
    private List<Integer> parseWindowOptions(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            if (!node.isArray()) {
                return List.of();
            }
            List<Integer> out = new ArrayList<>();
            node.forEach(n -> {
                if (n.canConvertToInt()) {
                    out.add(n.intValue());
                }
            });
            return out;
        } catch (Exception e) {
            log.warn("解析窗口档位失败：{}", e.getMessage());
            return List.of();
        }
    }
}
