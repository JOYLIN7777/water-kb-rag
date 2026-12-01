package com.joylin.waterkb.datasource;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 默认数据源：返回占位数据，用于框架搭建期与无真实水文库的环境。
 * 配 water.data.source=jdbc 或 http 后自动让位给对应实现。
 */
@Component
@ConditionalOnProperty(name = "water.data.source", havingValue = "mock", matchIfMissing = true)
public class MockWaterDataProvider implements WaterDataProvider {

    @Override
    public String sourceName() { return "mock"; }

    @Override
    public List<Map<String, Object>> query(String sql) {
        // 占位：真实接入前，Text2SQL 全链路可跑通但数据是模拟的
        return List.of(Map.of(
                "note", "当前为模拟数据源，配置 water.data.source=jdbc/http 后返回真实数据",
                "sqlEcho", sql));
    }

    @Override
    public List<String> listTables() {
        // 示例表名，让白名单勾选 UI 在 mock 模式也能演示；接真实数据源后返回实际表
        return List.of("st_hdm_r", "st_hdm_z", "st_station_r", "st_river_r", "st_gate_r");
    }
}
