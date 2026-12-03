package com.joylin.waterkb.datasource;

import java.util.List;
import java.util.Map;

/**
 * 水文数据访问抽象：Text2SQL 工具只依赖这个接口，不关心数据来自直连数据库还是业务接口。
 * 三种实现由配置 water.data.source 切换：mock（默认）/ jdbc / http。
 */
public interface WaterDataProvider {

    /**
     * 数据源标识，用于日志与审计
     */
    String sourceName();

    /**
     * 执行一条已经过 SqlGuard 校验的只读 SQL，返回行列表（每行 列名→值）。
     * jdbc 实现直接执行；http 实现把 SQL 下发给业务接口由其执行。
     *
     * @param sql 经校验的 SELECT 语句
     * @return 查询结果行，空结果返回空列表
     */
    List<Map<String, Object>> query(String sql);

    /**
     * 数据源是否可用（未配置连接信息时返回 false，调用方据此降级）
     */
    default boolean available() {
        return true;
    }

    /**
     * 列出数据源中的表（供后台白名单勾选）。
     * jdbc 查 information_schema；http 调接口；mock 给示例。
     * @return 表名列表
     */
    default List<String> listTables() {
        return List.of();
    }
}
