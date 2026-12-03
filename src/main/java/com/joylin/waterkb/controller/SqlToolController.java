package com.joylin.waterkb.controller;

import com.joylin.waterkb.dto.sqltool.DatasourceSaveDTO;
import com.joylin.waterkb.dto.sqltool.SqlToolSaveDTO;
import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.security.RequirePermission;
import com.joylin.waterkb.service.SqlToolService;
import com.joylin.waterkb.vo.DeleteResultVO;
import com.joylin.waterkb.vo.sqltool.DatasourceVO;
import com.joylin.waterkb.vo.sqltool.SqlToolVO;
import com.joylin.waterkb.vo.sqltool.SqlValidateVO;
import com.joylin.waterkb.vo.system.SystemVO.SqlTablesVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 固定 SQL 工具与数据源配置的后台管理接口。
 */
@RestController
@RequestMapping("/api/sql-tools")
@RequirePermission(Permission.SQL_TOOL_READ)
public class SqlToolController {

    private final SqlToolService service;

    public SqlToolController(SqlToolService service) { this.service = service; }

    @GetMapping
    public List<SqlToolVO> list() { return service.listTools(); }

    @GetMapping("/{id}")
    public SqlToolVO get(@PathVariable long id) { return service.findTool(id); }

    @GetMapping("/tables")
    public SqlTablesVO tables() {
        Map<String, Object> tables = service.listTables();
        List<String> names = tables.get("tables") instanceof List<?> list
                ? list.stream().map(String::valueOf).toList() : List.of();
        return new SqlTablesVO(String.valueOf(tables.get("source")), names);
    }

    @PostMapping("/validate")
    public SqlValidateVO validate(@Valid @RequestBody SqlToolSaveDTO dto) { return service.validate(dto); }

    @PostMapping
    @RequirePermission(Permission.SQL_TOOL_WRITE)
    public SqlToolVO create(@Valid @RequestBody SqlToolSaveDTO dto) { return service.create(dto); }

    @PutMapping("/{id}")
    @RequirePermission(Permission.SQL_TOOL_WRITE)
    public SqlToolVO update(@PathVariable long id, @Valid @RequestBody SqlToolSaveDTO dto) {
        return service.edit(id, dto);
    }

    @DeleteMapping("/{id}")
    @RequirePermission(Permission.SQL_TOOL_WRITE)
    public DeleteResultVO delete(@PathVariable long id) {
        service.delete(id);
        return new DeleteResultVO("SQL 工具已删除", true);
    }

    @GetMapping("/datasource")
    public DatasourceVO getDatasource() { return service.getDatasource(); }

    @PutMapping("/datasource")
    @RequirePermission(Permission.SQL_TOOL_WRITE)
    public DatasourceVO saveDatasource(@Valid @RequestBody DatasourceSaveDTO dto) {
        return service.saveDatasource(dto);
    }
}
