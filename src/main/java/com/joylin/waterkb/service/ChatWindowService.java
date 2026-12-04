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
 * 上下文窗口偏好服务。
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
     * 取本次对话生效的上下文窗口。
     */
    public int resolveWindowTokens(Long modelId) {
        List<Integer> allowed = List.of();
        try {
            ModelConfig config = modelId == null
                    ? modelConfigRepository.findActive("CHAT")
                    : modelConfigRepository.findById(modelId);
            if (config != null) {
                allowed = parseWindowOptions(config.getContextWindows());
            }
        } catch (Exception e) {
            log.warn("读取模型窗口档位失败：{}", e.getMessage());
        }
        try {
            Integer pref = userPreferenceStore.getContextWindowForCurrentUser();
            if (pref != null && pref > 0 && (allowed.isEmpty() || allowed.contains(pref))) {
                return pref;
            }
        } catch (Exception e) {
            log.warn("读取窗口偏好失败：{}", e.getMessage());
        }
        return UserPreferenceStore.DEFAULT_CONTEXT_WINDOW;
    }

    /**
     * 当前用户上下文窗口偏好及可选档位。
     */
    public ContextWindowVO myContextWindow() {
        List<Integer> allowed = List.of();
        try {
            ModelConfig config = modelConfigRepository.findActive("CHAT");
            if (config != null) {
                allowed = parseWindowOptions(config.getContextWindows());
            }
        } catch (Exception e) {
            log.warn("读取模型窗口档位失败：{}", e.getMessage());
        }
        if (allowed.isEmpty()) {
            allowed = FALLBACK_WINDOWS;
        }
        Integer pref = userPreferenceStore.getContextWindowForCurrentUser();
        boolean hasPref = pref != null && pref > 0 && allowed.contains(pref);
        return new ContextWindowVO(
                hasPref ? pref : UserPreferenceStore.DEFAULT_CONTEXT_WINDOW, allowed, !hasPref);
    }

    /**
     * 保存当前用户上下文窗口偏好。
     */
    public boolean saveMyContextWindow(int window) {
        if (!isWindowAllowed(window)) {
            return false;
        }
        userPreferenceStore.saveContextWindowForCurrentUser(window);
        return true;
    }

    /**
     * 该档位是否被任一可用对话模型支持。
     * 偏好是全局的一份，不能只按当前激活模型校验——否则先给 256K 模型选好档位，
     * 切到 128K 模型再改就一律被拒。
     */
    private boolean isWindowAllowed(int window) {
        try {
            for (ModelConfig config : modelConfigRepository.findAll()) {
                if (!"CHAT".equalsIgnoreCase(config.getType()) || !config.isActive() || !config.isEnabled()) {
                    continue;
                }
                if (parseWindowOptions(config.getContextWindows()).contains(window)) {
                    return true;
                }
            }
        } catch (Exception e) {
            log.warn("读取模型窗口档位失败：{}", e.getMessage());
        }
        return false;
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
