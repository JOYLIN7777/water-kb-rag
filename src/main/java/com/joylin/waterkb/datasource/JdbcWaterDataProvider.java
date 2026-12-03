package com.joylin.waterkb.datasource;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.joylin.waterkb.service.SqlRuntimeConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 直连水文库（只读账号）：从后台数据源配置读连接信息，懒创建 JdbcTemplate；
 * 连接串变化时自动重建。未配置时退回服务端环境变量 WATER_DB_*。
 */
@Component
public class JdbcWaterDataProvider implements WaterDataProvider {

    private static final Logger log = LoggerFactory.getLogger(JdbcWaterDataProvider.class);
    private final SqlRuntimeConfig config;
    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicReference<String> signature = new AtomicReference<>("");
    private final AtomicReference<JdbcTemplate> template = new AtomicReference<>();

    private final String envUrl;
    private final String envUser;
    private final String envPassword;
    private final String envDriver;

    public JdbcWaterDataProvider(SqlRuntimeConfig config,
                                 @Value("${WATER_DB_URL:}") String envUrl,
                                 @Value("${WATER_DB_USER:}") String envUser,
                                 @Value("${WATER_DB_PASSWORD:}") String envPassword,
                                 @Value("${WATER_DB_DRIVER:org.postgresql.Driver}") String envDriver) {
        this.config = config;
        this.envUrl = envUrl;
        this.envUser = envUser;
        this.envPassword = envPassword;
        this.envDriver = envDriver;
    }

    @Override
    public String sourceName() {
        return "jdbc";
    }

    /**
     * 按配置（优先后台表单，其次环境变量）构造并缓存 JdbcTemplate
     */
    private JdbcTemplate jdbc() {
        Map<String, Object> cfg = parseCfg();
        String url = str(cfg, "url", envUrl);
        String user = str(cfg, "user", envUser);
        String pass = str(cfg, "password", envPassword);
        String driver = str(cfg, "driver", envDriver);
        String sig = String.valueOf(url) + "|" + user + "|" + pass + "|" + driver;
        JdbcTemplate cur = template.get();
        if (cur != null && signature.get().equals(sig)) {
            return cur;
        }
        if (url == null || url.isBlank()) {
            throw new IllegalStateException("未配置 JDBC URL（后台数据源配置或 WATER_DB_URL）");
        }
        synchronized (this) {
            if (template.get() != null && signature.get().equals(sig)) {
                return template.get();
            }
            JdbcTemplate old = template.get();
            DataSource ds = DataSourceBuilder.create().url(url).username(user).password(pass)
                    .driverClassName(driver).build();
            template.set(new JdbcTemplate(ds));
            signature.set(sig);
            closeQuietly(old);
            log.info("水文库连接已建立：{}", url.replaceAll("password=[^&]*", "password=***"));
            return template.get();
        }
    }

    /**
     * 关闭被替换的旧数据源。
     */
    private void closeQuietly(JdbcTemplate old) {
        if (old == null) {
            return;
        }
        if (old.getDataSource() instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception e) {
                log.warn("关闭旧水文库连接失败：{}", e.getMessage());
            }
        }
    }

    private Map<String, Object> parseCfg() {
        try {
            return mapper.readValue(config.configJson(), Map.class);
        } catch (Exception e) {
            return Map.of();
        }
    }

    private static String str(Map<String, Object> m, String key, String fallback) {
        Object v = m.get(key);
        // "******" 表示前端未改密码，沿用环境变量/原值
        if (v == null || String.valueOf(v).isBlank() || "******".equals(String.valueOf(v))) {
            return fallback;
        }
        return String.valueOf(v);
    }

    @Override
    public boolean available() {
        try { jdbc().queryForObject("SELECT 1", Integer.class); return true; }
        catch (Exception e) { log.warn("水文库连接不可用：{}", e.getMessage()); return false; }
    }

    @Override
    public List<Map<String, Object>> query(String sql) {
        // 安全：调用方 SqlGuard 已保证只含 SELECT + 白名单表 + LIMIT；
        // 数据库账号本身也只授予 SELECT 权限（双重保险）
        return jdbc().queryForList(sql);
    }

    @Override
    public List<String> listTables() {
        return jdbc().queryForList(
                "SELECT table_name FROM information_schema.tables "
                        + "WHERE table_schema = 'public' AND table_type IN ('BASE TABLE','VIEW') "
                        + "ORDER BY table_name", String.class);
    }
}
