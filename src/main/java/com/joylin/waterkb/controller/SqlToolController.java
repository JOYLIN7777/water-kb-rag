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
import io.swagger.v3.oas.annotations.Operation;

/**
 * 固定 SQL 工具与数据源配置的后台管理接口。
 */
@RestController
@RequestMapping("/api/sql-tools")
@RequirePermission(Permission.SQL_TOOL_READ)
public class SqlToolController {

    private final SqlToolService service;

    public SqlToolController(SqlToolService service) {
        this.service = service;
    }

    /**
     * 固定SQL工具列表。
     */
    @Operation(summary = "固定SQL工具列表。")
    @GetMapping
    public List<SqlToolVO> list() {
        return service.listTools();
    }

    /**
     * 固定SQL工具详情。
     */
    @Operation(summary = "固定SQL工具详情。")
    @GetMapping("/{id}")
    public SqlToolVO get(@PathVariable long id) {
        return service.findTool(id);
    }

    /**
     * 数据源表清单。
     */
    @Operation(summary = "数据源表清单。")
    @GetMapping("/tables")
    public SqlTablesVO tables() {
        Map<String, Object> tables = service.listTables();
        List<String> names = tables.get("tables") instanceof List<?> list
                ? list.stream().map(String::valueOf).toList() : List.of();
        return new SqlTablesVO(String.valueOf(tables.get("source")), names);
    }

    /**
     * 校验SQL模板。
     */
    @Operation(summary = "校验SQL模板。")
    @PostMapping("/validate")
    public SqlValidateVO validate(@Valid @RequestBody SqlToolSaveDTO dto) {
        return service.validate(dto);
    }

    /**
     * 新增固定SQL工具。
     */
    @Operation(summary = "新增固定SQL工具。")
    @PostMapping
    @RequirePermission(Permission.SQL_TOOL_WRITE)
    public SqlToolVO create(@Valid @RequestBody SqlToolSaveDTO dto) {
        return service.create(dto);
    }

    /**
     * 修改固定SQL工具。
     */
    @Operation(summary = "修改固定SQL工具。")
    @PutMapping("/{id}")
    @RequirePermission(Permission.SQL_TOOL_WRITE)
    public SqlToolVO update(@PathVariable long id, @Valid @RequestBody SqlToolSaveDTO dto) {
        return service.edit(id, dto);
    }

    /**
     * 删除固定SQL工具。
     */
    @Operation(summary = "删除固定SQL工具。")
    @DeleteMapping("/{id}")
    @RequirePermission(Permission.SQL_TOOL_WRITE)
    public DeleteResultVO delete(@PathVariable long id) {
        service.delete(id);
        return new DeleteResultVO("SQL 工具已删除", true);
    }

    /**
     * 数据源配置。
     */
    @Operation(summary = "数据源配置。")
    @GetMapping("/datasource")
    public DatasourceVO getDatasource() {
        return service.getDatasource();
    }

    /**
     * 保存数据源配置。
     */
    @Operation(summary = "保存数据源配置。")
    @PutMapping("/datasource")
    @RequirePermission(Permission.SQL_TOOL_WRITE)
    public DatasourceVO saveDatasource(@Valid @RequestBody DatasourceSaveDTO dto) {
        return service.saveDatasource(dto);
    }
}
