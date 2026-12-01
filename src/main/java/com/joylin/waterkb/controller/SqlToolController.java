package com.joylin.waterkb.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.joylin.waterkb.datasource.WaterDataProvider;
import com.joylin.waterkb.mapper.SqlToolMapper;
import com.joylin.waterkb.model.SqlTool;
import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.security.RequirePermission;
import com.joylin.waterkb.service.SqlGuard;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 固定 SQL 工具与数据源配置的后台管理接口。
 * 固定工具优先于通用 Text2SQL；SQL 模板保存前必须过 SqlGuard 只读校验。
 */
@RestController
@RequestMapping("/api/sql-tools")
@RequirePermission(Permission.SQL_TOOL_READ)
public class SqlToolController {

    private final SqlToolMapper mapper;
    private final SqlGuard sqlGuard;
    private final WaterDataProvider provider;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public SqlToolController(SqlToolMapper mapper, SqlGuard sqlGuard, WaterDataProvider provider) {
        this.mapper = mapper;
        this.sqlGuard = sqlGuard;
        this.provider = provider;
    }

    /** 列出数据源中所有表，供后台勾选白名单 */
    @GetMapping("/tables")
    public Map<String, Object> tables() {
        try {
            return Map.of("source", provider.sourceName(), "tables", provider.listTables());
        } catch (Exception e) {
            return Map.of("source", provider.sourceName(), "tables", java.util.List.of(),
                    "message", "读取表列表失败：" + e.getMessage());
        }
    }

    @GetMapping
    public List<SqlTool> list() { return mapper.findAll(); }

    @GetMapping("/{id}")
    public ResponseEntity<SqlTool> get(@PathVariable long id) {
        SqlTool t = mapper.findById(id);
        return t == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(t);
    }

    /** 校验 SQL 模板是否合法（不落库，供前端保存前预检） */
    @PostMapping("/validate")
    public Map<String, Object> validate(@RequestBody SqlTool tool) {
        // 参数占位符先用示例值替换，再过闸门；确保模板结构合法
        String probe = fillParams(tool.getSqlTemplate(), tool.getParamsJson());
        SqlGuard.Result r = sqlGuard.check(probe);
        return Map.of("ok", r.ok(), "message", r.ok() ? "SQL 模板合法" : r.reason(),
                "normalized", r.ok() ? r.sql() : "");
    }

    @PostMapping
    @RequirePermission(Permission.SQL_TOOL_WRITE)
    public ResponseEntity<?> create(@RequestBody SqlTool tool) {
        String err = check(tool);
        if (err != null) return ResponseEntity.badRequest().body(Map.of("message", err));
        mapper.insert(tool);
        return ResponseEntity.ok(tool);
    }

    @PutMapping("/{id}")
    @RequirePermission(Permission.SQL_TOOL_WRITE)
    public ResponseEntity<?> update(@PathVariable long id, @RequestBody SqlTool tool) {
        if (mapper.findById(id) == null) return ResponseEntity.notFound().build();
        String err = check(tool);
        if (err != null) return ResponseEntity.badRequest().body(Map.of("message", err));
        tool.setId(id);
        mapper.update(tool);
        return ResponseEntity.ok(tool);
    }

    @DeleteMapping("/{id}")
    @RequirePermission(Permission.SQL_TOOL_WRITE)
    public Map<String, Object> delete(@PathVariable long id) {
        return Map.of("deleted", mapper.delete(id));
    }

    /** 参数占位符填示例值，供预检用 */
    private String fillParams(String sql, String paramsJson) {
        String out = sql == null ? "" : sql;
        try {
            var params = objectMapper.readTree(paramsJson == null || paramsJson.isBlank() ? "[]" : paramsJson);
            for (var p : params) out = out.replace("${" + p.path("name").asText() + "}", "'probe'");
        } catch (Exception ignored) { }
        return out;
    }

    private String check(SqlTool tool) {
        if (tool.getName() == null || tool.getName().isBlank()) return "工具名称不能为空";
        if (tool.getSqlTemplate() == null || tool.getSqlTemplate().isBlank()) return "SQL 模板不能为空";
        SqlGuard.Result r = sqlGuard.check(fillParams(tool.getSqlTemplate(), tool.getParamsJson()));
        if (!r.ok()) return "SQL 模板不合法：" + r.reason();
        return null;
    }

    // ===== 数据源配置 =====

    /** 从 Map 按驼峰/下划线两种 key 取值，缺失或 null 用默认值 */
    private static Object val(Map<String, Object> m, String camel, String snake, Object def) {
        Object v = m.get(camel);
        if (v == null) v = m.get(snake);
        return v == null ? def : v;
    }

    @GetMapping("/datasource")
    public Map<String, Object> getDatasource() {
        Map<String, Object> db = mapper.findDatasource();
        if (db == null) return Map.of("sourceType", "mock", "configJson", "{}",
                "schemaText", "", "allowedTables", "", "maxRows", 200);
        // 显式归一化驼峰：MyBatis 返回 Map 时列名大小写/别名行为因数据库而异，
        // 前端若拿到 undefined 会 .split 崩溃导致整页白屏，这里保证字段永远存在
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sourceType", val(db, "sourceType", "source_type", "mock"));
        out.put("configJson", val(db, "configJson", "config_json", "{}"));
        out.put("schemaText", val(db, "schemaText", "schema_text", ""));
        out.put("allowedTables", val(db, "allowedTables", "allowed_tables", ""));
        out.put("maxRows", val(db, "maxRows", "max_rows", 200));
        try {
            Map<String, Object> cfg = objectMapper.readValue(String.valueOf(out.get("configJson")), Map.class);
            Map<String, Object> masked = new LinkedHashMap<>(cfg);
            for (String k : List.of("password", "token")) {
                if (masked.containsKey(k) && masked.get(k) != null && !String.valueOf(masked.get(k)).isEmpty()) {
                    masked.put(k, "******");
                }
            }
            out.put("configJson", objectMapper.writeValueAsString(masked));
        } catch (Exception ignored) { }
        return out;
    }

    @PutMapping("/datasource")
    @RequirePermission(Permission.SQL_TOOL_WRITE)
    public ResponseEntity<?> saveDatasource(@RequestBody Map<String, Object> body) {
        String type = String.valueOf(body.getOrDefault("sourceType", "mock"));
        if (!List.of("mock", "jdbc", "http").contains(type)) {
            return ResponseEntity.badRequest().body(Map.of("message", "数据源类型只能是 mock/jdbc/http"));
        }
        // 脱敏占位符 "******" 表示保持原值
        Map<String, Object> db = mapper.findDatasource();
        if (db != null) {
            try {
                Map<String, Object> old = objectMapper.readValue(String.valueOf(val(db, "configJson", "config_json", "{}")), Map.class);
                Map<String, Object> now = objectMapper.readValue(String.valueOf(body.get("configJson")), Map.class);
                for (String k : List.of("password", "token")) {
                    if ("******".equals(String.valueOf(now.get(k)))) now.put(k, old.get(k));
                }
                body.put("configJson", objectMapper.writeValueAsString(now));
            } catch (Exception ignored) { }
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("sourceType", type);
        row.put("configJson", body.getOrDefault("configJson", "{}"));
        row.put("schemaText", body.getOrDefault("schemaText", ""));
        row.put("allowedTables", body.getOrDefault("allowedTables", ""));
        row.put("maxRows", body.getOrDefault("maxRows", 200));
        if (db == null) mapper.insertDatasource(row); else mapper.updateDatasource(row);
        return ResponseEntity.ok(Map.of("saved", true));
    }
}
