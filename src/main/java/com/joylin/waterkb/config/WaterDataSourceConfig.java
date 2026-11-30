package com.joylin.waterkb.config;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

/**
 * 水文库独立数据源（仅 source=jdbc 时创建），与项目自身元数据库隔离。
 * 连接信息全部走环境变量，不写死在代码/配置里；数据库账号应为只读账号。
 */
@Configuration
@ConditionalOnProperty(name = "water.data.source", havingValue = "jdbc")
public class WaterDataSourceConfig {

    @Bean("waterDataSource")
    public DataSource waterDataSource() {
        return DataSourceBuilder.create()
                .url(System.getenv("WATER_DB_URL"))
                .username(System.getenv("WATER_DB_USER"))
                .password(System.getenv("WATER_DB_PASSWORD"))
                .driverClassName(System.getenv().getOrDefault("WATER_DB_DRIVER", "org.postgresql.Driver"))
                .build();
    }

    @Bean("waterJdbcTemplate")
    public JdbcTemplate waterJdbcTemplate(@Qualifier("waterDataSource") DataSource ds) {
        return new JdbcTemplate(ds);
    }
}
