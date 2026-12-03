package com.joylin.waterkb.dto;

import com.joylin.waterkb.model.ModelConfig;

/**
 * 模型配置保存请求体。
 */
public record ModelConfigSaveDTO(String name, String type, String baseUrl, String apiKey,
                                 String model, Integer dimensions, Integer contextWindow,
                                 String contextWindows, Boolean enabled) {

    public ModelConfigSaveDTO {
        if (contextWindow == null) {
            contextWindow = 128000;
        }
    }

    /**
     * 转为实体供连通性测试使用。
     */
    public ModelConfig toModelConfig() {
        ModelConfig c = new ModelConfig();
        c.setName(name);
        c.setType(type);
        c.setBaseUrl(baseUrl);
        c.setApiKey(apiKey);
        c.setModel(model);
        c.setDimensions(dimensions);
        c.setContextWindow(contextWindow);
        c.setContextWindows(contextWindows);
        c.setEnabled(enabled == null || enabled);
        return c;
    }
}
