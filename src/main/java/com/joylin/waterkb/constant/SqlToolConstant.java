package com.joylin.waterkb.constant;

import java.util.List;

/**
 * 水文 SQL 工具与数据源配置常量。
 */
public final class SqlToolConstant {

    public static final String SOURCE_MOCK = "mock";
    public static final String SOURCE_JDBC = "jdbc";
    public static final String SOURCE_HTTP = "http";
    // mock 类型已移除：不允许再配置模拟数据源，所有查询必须走真实库/接口
    public static final List<String> SOURCE_TYPES = List.of(SOURCE_JDBC, SOURCE_HTTP);

    public static final String MASK_PLACEHOLDER = "******";
    public static final List<String> SECRET_KEYS = List.of("password", "token");

    public static final int DEFAULT_MAX_ROWS = 200;
    public static final int MAX_ROWS_LIMIT = 2000;
    public static final String DEFAULT_DRIVER = "org.postgresql.Driver";
    public static final String DEFAULT_SCHEMA = "public";

    private SqlToolConstant() {
    }
}
