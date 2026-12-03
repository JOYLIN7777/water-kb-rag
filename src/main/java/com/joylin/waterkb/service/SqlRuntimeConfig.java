package com.joylin.waterkb.service;

import com.joylin.waterkb.constant.SqlToolConstant;
import com.joylin.waterkb.mapper.SqlToolMapper;
import com.joylin.waterkb.model.SqlDatasource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 后台数据源配置的运行时读取，带短缓存。
 */
@Service
public class SqlRuntimeConfig {

    private static final Logger log = LoggerFactory.getLogger(SqlRuntimeConfig.class);
    private static final long CACHE_MS = 3000;

    private final SqlToolMapper mapper;
    private volatile SqlDatasource cached;
    private volatile long cachedAt;

    public SqlRuntimeConfig(SqlToolMapper mapper) {
        this.mapper = mapper;
    }

    public SqlDatasource get() {
        long now = System.currentTimeMillis();
        if (cached != null && now - cachedAt < CACHE_MS) {
            return cached;
        }
        synchronized (this) {
            // 锁内重新取时间：等待锁期间时间已流逝，用外面的 now 会误判缓存新鲜度
            long lockedNow = System.currentTimeMillis();
            if (cached != null && lockedNow - cachedAt < CACHE_MS) {
                return cached;
            }
            try {
                cached = mapper.findDatasource();
            } catch (Exception e) {
                log.warn("读取数据源配置失败，沿用上一次缓存", e);
            }
            if (cached == null) {
                cached = new SqlDatasource();
            }
            cachedAt = lockedNow;
            return cached;
        }
    }

    public String sourceType() {
        String type = get().getSourceType();
        return type == null || type.isBlank() ? SqlToolConstant.SOURCE_JDBC : type;
    }

    public String configJson() {
        String json = get().getConfigJson();
        return json == null ? "{}" : json;
    }

    public String schemaText() {
        String text = get().getSchemaText();
        return text == null ? "" : text;
    }

    public String allowedTables() {
        String tables = get().getAllowedTables();
        return tables == null ? "" : tables;
    }

    public int maxRows() {
        Integer rows = get().getMaxRows();
        return rows == null || rows <= 0 ? SqlToolConstant.DEFAULT_MAX_ROWS : rows;
    }

    /**
     * 后台保存后主动清缓存，立即生效
     */
    public void invalidate() {
        cachedAt = 0;
    }
}
