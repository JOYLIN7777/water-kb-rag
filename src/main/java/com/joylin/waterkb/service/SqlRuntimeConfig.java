package com.joylin.waterkb.service;

import com.joylin.waterkb.mapper.SqlToolMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * 后台配置的数据源参数运行时读取（带短缓存）。
 * 后台改了 sql_datasource 后，无需重启即可在问答中生效。
 */
@Service
public class SqlRuntimeConfig {

    private static final Logger log = LoggerFactory.getLogger(SqlRuntimeConfig.class);
    private static final long CACHE_MS = 3000;

    private final SqlToolMapper mapper;
    private volatile Map<String, Object> cached;
    private volatile long cachedAt;

    public SqlRuntimeConfig(SqlToolMapper mapper) { this.mapper = mapper; }

    public Map<String, Object> get() {
        long now = System.currentTimeMillis();
        if (cached != null && now - cachedAt < CACHE_MS) return cached;
        synchronized (this) {
            if (cached != null && now - cachedAt < CACHE_MS) return cached;
            try {
                Map<String, Object> db = mapper.findDatasource();
                cached = db == null ? Map.of() : db;
            } catch (Exception e) {
                log.warn("读取SQL数据源配置失败，沿用缓存：{}", e.getMessage());
                if (cached == null) cached = Map.of();
            }
            cachedAt = System.currentTimeMillis();
            return cached;
        }
    }

    public String sourceType() { return str("sourceType", "mock"); }

    /** 数据源连接配置 JSON（前台配置优先） */
    public String configJson() { return str("configJson", "{}"); }
    public String schemaText() { return str("schemaText", ""); }
    public String allowedTables() { return str("allowedTables", ""); }

    public int maxRows() {
        Object v = get().get("maxRows");
        try { return v == null ? 200 : Integer.parseInt(String.valueOf(v)); }
        catch (Exception e) { return 200; }
    }

    /** 后台保存后主动清缓存，立即生效 */
    public void invalidate() { cachedAt = 0; }

    private String str(String key, String def) {
        Object v = get().get(key);
        return v == null ? def : String.valueOf(v);
    }
}
