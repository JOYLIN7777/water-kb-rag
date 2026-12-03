package com.joylin.waterkb.service.impl;

import com.joylin.waterkb.common.exception.BizException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.joylin.waterkb.constant.SqlToolConstant;
import com.joylin.waterkb.datasource.WaterDataProvider;
import com.joylin.waterkb.dto.sqltool.DatasourceSaveDTO;
import com.joylin.waterkb.dto.sqltool.SqlToolSaveDTO;
import com.joylin.waterkb.mapper.SqlToolMapper;
import com.joylin.waterkb.model.SqlTool;
import com.joylin.waterkb.model.SqlDatasource;
import com.joylin.waterkb.service.SqlGuard;
import com.joylin.waterkb.service.SqlRuntimeConfig;
import com.joylin.waterkb.service.SqlToolService;
import com.joylin.waterkb.vo.sqltool.DatasourceVO;
import com.joylin.waterkb.vo.sqltool.SqlToolVO;
import com.joylin.waterkb.vo.sqltool.SqlValidateVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 固定 SQL 工具与数据源配置业务实现。
 */
@Service
public class SqlToolServiceImpl implements SqlToolService {

    private static final Logger log = LoggerFactory.getLogger(SqlToolServiceImpl.class);

    private final SqlToolMapper mapper;
    private final SqlGuard sqlGuard;
    private final WaterDataProvider provider;
    private final ObjectMapper objectMapper;
    private final SqlRuntimeConfig runtimeConfig;

    public SqlToolServiceImpl(SqlToolMapper mapper, SqlGuard sqlGuard,
                              WaterDataProvider provider, ObjectMapper objectMapper,
                              SqlRuntimeConfig runtimeConfig) {
        this.mapper = mapper;
        this.sqlGuard = sqlGuard;
        this.provider = provider;
        this.objectMapper = objectMapper;
        this.runtimeConfig = runtimeConfig;
    }

    @Override
    public List<SqlToolVO> listTools() {
        return mapper.findAll().stream().map(this::toVO).toList();
    }

    @Override
    public SqlToolVO findTool(long id) {
        SqlTool tool = mapper.findById(id);
        if (tool == null) {
            throw BizException.notFound("SQL 工具不存在：" + id);
        }
        return toVO(tool);
    }

    @Override
    public SqlValidateVO validate(SqlToolSaveDTO dto) {
        SqlGuard.Result result = sqlGuard.check(fillParams(dto.getSqlTemplate(), dto.getParamsJson()));
        SqlValidateVO vo = new SqlValidateVO();
        vo.setOk(result.ok());
        vo.setMessage(result.ok() ? "SQL 模板合法" : result.reason());
        vo.setNormalized(result.ok() ? result.sql() : "");
        return vo;
    }

    @Override
    public SqlToolVO create(SqlToolSaveDTO dto) {
        checkTool(dto);
        SqlTool tool = new SqlTool();
        apply(dto, tool);
        tool.setEnabled(dto.getEnabled() == null || dto.getEnabled());
        mapper.insert(tool);
        return findTool(tool.getId());
    }

    @Override
    public SqlToolVO edit(long id, SqlToolSaveDTO dto) {
        if (mapper.findById(id) == null) {
            throw BizException.notFound("SQL 工具不存在：" + id);
        }
        checkTool(dto);
        SqlTool tool = new SqlTool();
        apply(dto, tool);
        tool.setId(id);
        tool.setEnabled(dto.getEnabled() == null || dto.getEnabled());
        mapper.update(tool);
        return findTool(id);
    }

    @Override
    public void delete(long id) {
        if (mapper.delete(id) == 0) {
            throw BizException.notFound("SQL 工具不存在：" + id);
        }
    }

    @Override
    public Map<String, Object> listTables() {
        List<String> tables;
        try {
            tables = provider.listTables();
        } catch (Exception e) {
            log.warn("读取数据源表列表失败，返回空列表", e);
            tables = List.of();
        }
        return Map.of("source", provider.sourceName(), "tables", tables);
    }

    @Override
    public DatasourceVO getDatasource() {
        SqlDatasource db = mapper.findDatasource();
        if (db == null) {
            return defaultDatasource();
        }
        DatasourceVO vo = new DatasourceVO();
        vo.setSourceType(db.getSourceType());
        vo.setSchemaText(db.getSchemaText() == null ? "" : db.getSchemaText());
        vo.setAllowedTables(db.getAllowedTables() == null ? "" : db.getAllowedTables());
        vo.setMaxRows(db.getMaxRows() == null ? SqlToolConstant.DEFAULT_MAX_ROWS : db.getMaxRows());
        vo.setConfigJson(maskSecrets(db.getConfigJson() == null ? "{}" : db.getConfigJson()));
        return vo;
    }

    @Override
    public DatasourceVO saveDatasource(DatasourceSaveDTO dto) {
        String type = dto.getSourceType();
        if (!SqlToolConstant.SOURCE_TYPES.contains(type)) {
            throw BizException.badRequest("数据源类型只能是 jdbc/http");
        }
        int maxRows = dto.getMaxRows() == null ? SqlToolConstant.DEFAULT_MAX_ROWS : dto.getMaxRows();
        if (maxRows <= 0 || maxRows > SqlToolConstant.MAX_ROWS_LIMIT) {
            throw BizException.badRequest("最大返回行数须在 1 到 " + SqlToolConstant.MAX_ROWS_LIMIT + " 之间");
        }
        String configJson = restoreSecrets(dto.getConfigJson());
        SqlDatasource old = mapper.findDatasource();
        SqlDatasource row = new SqlDatasource();
        row.setSourceType(type);
        row.setConfigJson(configJson);
        row.setSchemaText(dto.getSchemaText() == null ? "" : dto.getSchemaText());
        row.setAllowedTables(dto.getAllowedTables() == null ? "" : dto.getAllowedTables());
        row.setMaxRows(maxRows);
        if (old == null) {
            mapper.insertDatasource(row);
        } else {
            mapper.updateDatasource(row);
        }
        runtimeConfig.invalidate();
        return getDatasource();
    }

    /**
     * SQL 模板校验在 Service 层完成，Controller 只负责参数绑定
     */
    private void checkTool(SqlToolSaveDTO dto) {
        if (dto.getSqlTemplate() == null || dto.getSqlTemplate().isBlank()) {
            throw BizException.badRequest("SQL 模板不能为空");
        }
        SqlGuard.Result result = sqlGuard.check(fillParams(dto.getSqlTemplate(), dto.getParamsJson()));
        if (!result.ok()) {
            throw BizException.badRequest("SQL 模板不合法：" + result.reason());
        }
    }

    /**
     * 参数占位符填示例值，供预检用；JSON 非法时按空数组处理
     */
    private String fillParams(String sql, String paramsJson) {
        String out = sql == null ? "" : sql;
        try {
            var params = objectMapper.readTree(paramsJson == null || paramsJson.isBlank() ? "[]" : paramsJson);
            for (var p : params) {
                out = out.replace("${" + p.path("name").asText() + "}", "'probe'");
            }
        } catch (Exception e) {
            log.warn("SQL 工具参数定义解析失败，按无参数处理", e);
        }
        return out;
    }

    private String maskSecrets(String configJson) {
        try {
            Map<String, Object> cfg = objectMapper.readValue(configJson, Map.class);
            Map<String, Object> masked = new LinkedHashMap<>(cfg);
            for (String key : SqlToolConstant.SECRET_KEYS) {
                Object value = masked.get(key);
                if (value != null && !String.valueOf(value).isEmpty()) {
                    masked.put(key, SqlToolConstant.MASK_PLACEHOLDER);
                }
            }
            return objectMapper.writeValueAsString(masked);
        } catch (Exception e) {
            log.warn("数据源配置脱敏失败，返回原始配置", e);
            return configJson;
        }
    }

    /**
     * 掩码占位符表示保持原值，恢复为库中原密码
     */
    private String restoreSecrets(String configJson) {
        SqlDatasource old = mapper.findDatasource();
        if (old == null) {
            return configJson;
        }
        try {
            Map<String, Object> before = objectMapper.readValue(
                    old.getConfigJson() == null ? "{}" : old.getConfigJson(), Map.class);
            Map<String, Object> now = objectMapper.readValue(
                    configJson == null || configJson.isBlank() ? "{}" : configJson, Map.class);
            for (String key : SqlToolConstant.SECRET_KEYS) {
                if (SqlToolConstant.MASK_PLACEHOLDER.equals(String.valueOf(now.get(key)))) {
                    now.put(key, before.get(key));
                }
            }
            return objectMapper.writeValueAsString(now);
        } catch (Exception e) {
            log.warn("数据源配置掩码还原失败，使用提交配置", e);
            return configJson;
        }
    }

    private DatasourceVO defaultDatasource() {
        DatasourceVO vo = new DatasourceVO();
        vo.setSourceType(SqlToolConstant.SOURCE_JDBC);
        vo.setConfigJson("{}");
        vo.setSchemaText("");
        vo.setAllowedTables("");
        vo.setMaxRows(SqlToolConstant.DEFAULT_MAX_ROWS);
        return vo;
    }

    private SqlToolVO toVO(SqlTool tool) {
        SqlToolVO vo = new SqlToolVO();
        vo.setId(tool.getId());
        vo.setName(tool.getName());
        vo.setDescription(tool.getDescription());
        vo.setParamsJson(tool.getParamsJson());
        vo.setSqlTemplate(tool.getSqlTemplate());
        vo.setEnabled(tool.getEnabled());
        return vo;
    }

    private void apply(SqlToolSaveDTO dto, SqlTool tool) {
        tool.setName(dto.getName());
        tool.setDescription(dto.getDescription());
        tool.setParamsJson(dto.getParamsJson());
        tool.setSqlTemplate(dto.getSqlTemplate());
    }

}
