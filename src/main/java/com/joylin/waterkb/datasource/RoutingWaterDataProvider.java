package com.joylin.waterkb.datasource;

import com.joylin.waterkb.service.SqlRuntimeConfig;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 路由数据源：按后台配置的 sourceType 动态选 mock/jdbc/http。
 * 用 @Primary 让业务注入点只依赖 WaterDataProvider 接口，不必关心当前类型。
 */
@Component
@Primary
public class RoutingWaterDataProvider implements WaterDataProvider {

    private final SqlRuntimeConfig config;
    private final MockWaterDataProvider mock;
    private final JdbcWaterDataProvider jdbc;
    private final HttpWaterDataProvider http;

    public RoutingWaterDataProvider(SqlRuntimeConfig config, MockWaterDataProvider mock,
                                    JdbcWaterDataProvider jdbc, HttpWaterDataProvider http) {
        this.config = config;
        this.mock = mock;
        this.jdbc = jdbc;
        this.http = http;
    }

    private WaterDataProvider active() {
        String type = String.valueOf(config.sourceType() == null ? "mock" : config.sourceType());
        return switch (type.toLowerCase()) {
            case "jdbc" -> jdbc;
            case "http" -> http;
            default -> mock;
        };
    }

    @Override public String sourceName() { return active().sourceName(); }
    @Override public boolean available() { return active().available(); }
    @Override public List<Map<String, Object>> query(String sql) { return active().query(sql); }
    @Override public List<String> listTables() { return active().listTables(); }
}
