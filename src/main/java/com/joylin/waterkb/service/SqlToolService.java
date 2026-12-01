package com.joylin.waterkb.service;

import com.joylin.waterkb.dto.sqltool.DatasourceSaveDTO;
import com.joylin.waterkb.dto.sqltool.SqlToolSaveDTO;
import com.joylin.waterkb.vo.sqltool.DatasourceVO;
import com.joylin.waterkb.vo.sqltool.SqlToolVO;
import com.joylin.waterkb.vo.sqltool.SqlValidateVO;

import java.util.List;
import java.util.Map;

/**
 * 固定 SQL 工具与数据源配置业务能力。
 */
public interface SqlToolService {

    List<SqlToolVO> listTools();

    SqlToolVO findTool(long id);

    SqlValidateVO validate(SqlToolSaveDTO dto);

    SqlToolVO create(SqlToolSaveDTO dto);

    SqlToolVO edit(long id, SqlToolSaveDTO dto);

    void delete(long id);

    Map<String, Object> listTables();

    DatasourceVO getDatasource();

    DatasourceVO saveDatasource(DatasourceSaveDTO dto);
}
