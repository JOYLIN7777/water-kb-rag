package com.joylin.waterkb.mapper;

import com.joylin.waterkb.model.SqlDatasource;
import com.joylin.waterkb.model.SqlTool;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/**
 * 固定 SQL 工具与数据源配置的数据访问。SQL 全部写在 SqlToolMapper.xml。
 */
@Mapper
public interface SqlToolMapper {

    List<SqlTool> findAll();

    List<SqlTool> findEnabled();

    SqlTool findById(@Param("id") long id);

    int insert(SqlTool tool);

    int update(SqlTool tool);

    int delete(@Param("id") long id);

    SqlDatasource findDatasource();

    int insertDatasource(SqlDatasource config);

    int updateDatasource(SqlDatasource config);
}
