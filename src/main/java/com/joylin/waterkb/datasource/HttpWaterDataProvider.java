package com.joylin.waterkb.datasource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

/**
 * 通过业务接口取数（信创/内网环境推荐）：把 SQL 下发给水文业务系统的查询接口，
 * 由对方在其库内执行只读查询。接口地址/令牌由配置注入，不落代码。
 * 仅当 water.data.source=http 时启用。
 */
@Component
@ConditionalOnProperty(name = "water.data.source", havingValue = "http")
public class HttpWaterDataProvider implements WaterDataProvider {

    private static final Logger log = LoggerFactory.getLogger(HttpWaterDataProvider.class);

    @Value("${water.data.http.url:}")
    private String url;

    @Value("${water.data.http.token:}")
    private String token;

    private final RestClient client = RestClient.create();

    @Override
    public String sourceName() { return "http"; }

    @Override
    public boolean available() { return url != null && !url.isBlank(); }

    @Override
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> query(String sql) {
        if (!available()) throw new IllegalStateException("未配置水情查询接口地址 water.data.http.url");
        try {
            Map<String, Object> body = Map.of("sql", sql);
            Object result = client.post()
                    .uri(url)
                    .header("Authorization", "Bearer " + token)
                    .body(body)
                    .retrieve()
                    .body(Object.class);
            if (result instanceof List<?> list) {
                return (List<Map<String, Object>>) list;
            }
            // 接口若返回 {data:[...]} 结构
            if (result instanceof Map<?, ?> map && map.get("data") instanceof List<?> list) {
                return (List<Map<String, Object>>) list;
            }
            log.warn("水情接口返回格式无法识别：{}", result);
            return List.of();
        } catch (Exception e) {
            log.error("调用水情查询接口失败：{}", e.getMessage());
            throw new IllegalStateException("水情查询服务暂时不可用", e);
        }
    }
}
