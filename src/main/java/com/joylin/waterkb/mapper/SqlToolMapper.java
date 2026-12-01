package com.joylin.waterkb.mapper;

import com.joylin.waterkb.model.SqlTool;
import org.apache.ibatis.annotations.*;

import java.util.List;
import java.util.Map;

/** 固定 SQL 工具的 CRUD（注解 Mapper，与项目现有 Mapper 风格一致） */
@Mapper
public interface SqlToolMapper {

    @Select("SELECT id, name, description, params_json AS paramsJson, sql_template AS sqlTemplate, enabled "
            + "FROM sql_tool ORDER BY id")
    List<SqlTool> findAll();

    @Select("SELECT id, name, description, params_json AS paramsJson, sql_template AS sqlTemplate, enabled "
            + "FROM sql_tool WHERE enabled = TRUE ORDER BY id")
    List<SqlTool> findEnabled();

    @Select("SELECT id, name, description, params_json AS paramsJson, sql_template AS sqlTemplate, enabled "
            + "FROM sql_tool WHERE id = #{id}")
    SqlTool findById(@Param("id") long id);

    @Insert("INSERT INTO sql_tool(name, description, params_json, sql_template, enabled) "
            + "VALUES(#{name}, #{description}, #{paramsJson}, #{sqlTemplate}, #{enabled})")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(SqlTool tool);

    @Update("UPDATE sql_tool SET name=#{name}, description=#{description}, params_json=#{paramsJson}, "
            + "sql_template=#{sqlTemplate}, enabled=#{enabled}, updated_at=CURRENT_TIMESTAMP WHERE id=#{id}")
    int update(SqlTool tool);

    @Delete("DELETE FROM sql_tool WHERE id=#{id}")
    int delete(@Param("id") long id);

    /** 数据源配置：单行 */
    // PostgreSQL 会把未加引号的别名折叠成小写，MyBatis 返回 Map 时 key 就是小写，
    // 前端按驼峰读会拿到 undefined 并导致 .split 崩溃 → 别名必须加双引号保留驼峰
    @Select("SELECT source_type AS \"sourceType\", config_json AS \"configJson\", "
            + "schema_text AS \"schemaText\", allowed_tables AS \"allowedTables\", "
            + "max_rows AS \"maxRows\" FROM sql_datasource LIMIT 1")
    Map<String, Object> findDatasource();

    @Insert("INSERT INTO sql_datasource(source_type, config_json, schema_text, allowed_tables, max_rows) "
            + "VALUES(#{sourceType}, #{configJson}, #{schemaText}, #{allowedTables}, #{maxRows})")
    int insertDatasource(Map<String, Object> config);

    @Update("UPDATE sql_datasource SET source_type=#{sourceType}, config_json=#{configJson}, "
            + "schema_text=#{schemaText}, allowed_tables=#{allowedTables}, max_rows=#{maxRows}, "
            + "updated_at=CURRENT_TIMESTAMP")
    int updateDatasource(Map<String, Object> config);
}
