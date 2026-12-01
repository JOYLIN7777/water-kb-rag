package com.joylin.waterkb.datasource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 直连水文库（只读账号）：用独立的 JdbcTemplate（waterJdbcTemplate）执行 SELECT。
 * 仅当 water.data.source=jdbc 时启用；SQL 在进入本类前已经过 SqlGuard 校验。
 */
@Component
@ConditionalOnProperty(name = "water.data.source", havingValue = "jdbc")
public class JdbcWaterDataProvider implements WaterDataProvider {

    private static final Logger log = LoggerFactory.getLogger(JdbcWaterDataProvider.class);
    private final JdbcTemplate jdbc;

    public JdbcWaterDataProvider(JdbcTemplate waterJdbcTemplate) {
        this.jdbc = waterJdbcTemplate;
    }

    @Override
    public String sourceName() { return "jdbc"; }

    @Override
    public boolean available() {
        try { jdbc.queryForObject("SELECT 1", Integer.class); return true; }
        catch (Exception e) { log.warn("水文库连接不可用：{}", e.getMessage()); return false; }
    }

    @Override
    public List<Map<String, Object>> query(String sql) {
        // 安全：调用方 SqlGuard 已保证只含 SELECT + 白名单表 + LIMIT；
        // 数据库账号本身也只授予 SELECT 权限（双重保险）
        return jdbc.queryForList(sql);
    }

    @Override
    public List<String> listTables() {
        // 只读查询元数据：当前库 public schema 下的所有表/视图
        return jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables "
                        + "WHERE table_schema = 'public' AND table_type IN ('BASE TABLE','VIEW') "
                        + "ORDER BY table_name", String.class);
    }
}
