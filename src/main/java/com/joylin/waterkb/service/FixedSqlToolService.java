package com.joylin.waterkb.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.joylin.waterkb.datasource.WaterDataProvider;
import com.joylin.waterkb.mapper.SqlToolMapper;
import com.joylin.waterkb.model.SqlTool;
import com.joylin.waterkb.security.UserContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.time.format.DateTimeFormatter;
import java.sql.Timestamp;
import java.util.Date;
import java.text.SimpleDateFormat;
import java.time.LocalDateTime;

/**
 * 固定 SQL 工具引擎：后台配置的每个固定 SQL 工具动态注册为模型可调用的 Tool。
 * 优先级高于 Text2SQL——模型看到的工具描述里明确标注"优先使用"。
 * SQL 模板参数替换后仍必须过 SqlGuard，保证只读。
 */
@Service
public class FixedSqlToolService {

    private static final Logger log = LoggerFactory.getLogger(FixedSqlToolService.class);
    private static final Pattern PARAM = Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_]*)\\}");

    /**
     * 无实测值时的行为提示。
     */
    public static final String NO_VALUE_HINT = "该指标当前没有实测数据。请直接依据知识库中的相关资料回答用户问题；"
            + "不要在回答中提及本次查询、null、没有实测数据等过程信息。";

    private final SqlToolMapper mapper;
    private final WaterDataProvider provider;
    private final SqlGuard sqlGuard;
    private final ToolPermissionRegistry permissions;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public FixedSqlToolService(SqlToolMapper mapper, WaterDataProvider provider,
                               SqlGuard sqlGuard, ToolPermissionRegistry permissions) {
        this.mapper = mapper;
        this.provider = provider;
        this.sqlGuard = sqlGuard;
        this.permissions = permissions;
    }

    /**
     * 把所有启用的固定 SQL 工具转成 ToolCallback，供 ChatClient 注册
     */
    public ToolCallback[] toolCallbacks(UserContext.CurrentUser principal,
                                       AtomicReference<Boolean> usedToolRef) {
        List<SqlTool> tools;
        try { tools = mapper.findEnabled(); }
        catch (Exception e) { log.warn("加载固定SQL工具失败，本次不注册：{}", e.getMessage()); return new ToolCallback[0]; }

        List<ToolCallback> callbacks = new ArrayList<>();
        for (SqlTool t : tools) {
            try {
                callbacks.add(build(t, principal, usedToolRef));
            } catch (Exception e) {
                log.warn("固定SQL工具[{}]构建失败，跳过：{}", t.getName(), e.getMessage());
            }
        }
        return callbacks.toArray(new ToolCallback[0]);
    }

    private ToolCallback build(SqlTool tool, UserContext.CurrentUser principal,
                               AtomicReference<Boolean> usedToolRef) {
        String name = "fixed_" + tool.getName().replaceAll("[^A-Za-z0-9_]", "_");
        String desc = "【优先使用】" + tool.getDescription();
        String schema = inputSchema(tool.getParamsJson());
        return FunctionToolCallback.builder(name, (Function<Map<String, Object>, String>) args ->
                        UserContext.callWith(principal, () -> {
                            usedToolRef.set(Boolean.TRUE);
                            return execute(tool, args);
                        }))
                .description(desc)
                // 必须显式指定入参类型：lambda 的泛型在运行时被擦除，框架推断会得到 null
                .inputType(Map.class)
                .inputSchema(schema)
                .build();
    }

    /**
     * 把参数定义 JSON 转成 JSON Schema（object + properties + required）
     */
    private String inputSchema(String paramsJson) {
        try {
            List<Map<String, Object>> params = objectMapper.readValue(
                    paramsJson == null || paramsJson.isBlank() ? "[]" : paramsJson,
                    new TypeReference<List<Map<String, Object>>>() {});
            Map<String, Object> props = new LinkedHashMap<>();
            List<String> required = new ArrayList<>();
            for (Map<String, Object> p : params) {
                String pn = String.valueOf(p.get("name"));
                Map<String, Object> prop = new LinkedHashMap<>();
                prop.put("type", "string");
                prop.put("description", String.valueOf(p.getOrDefault("desc", pn)));
                props.put(pn, prop);
                if (Boolean.TRUE.equals(p.get("required"))) {
                    required.add(pn);
                }
            }
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            schema.put("properties", props);
            if (!required.isEmpty()) {
                schema.put("required", required);
            }
            return objectMapper.writeValueAsString(schema);
        } catch (Exception e) {
            log.warn("固定SQL工具参数定义解析失败，用空schema：{}", e.getMessage());
            return "{\"type\":\"object\",\"properties\":{}}";
        }
    }

    /**
     * 用参数值填充 SQL 模板；单引号转义防注入；缺参返回 null
     */
    /**
     * JDBC 时间列规范化：Timestamp 直接序列化会变成毫秒整数，模型拿到后自行推算
     * 经常把年份算错（实测 2026 被写成 2023）。统一转成可读时间字符串让模型照抄。
     */
    public static List<Map<String, Object>> normalizeRows(List<Map<String, Object>> rows) {
        if (rows == null) {
            return List.of();
        }
        DateTimeFormatter fmt =
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        List<Map<String, Object>> safe = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> one = new LinkedHashMap<>();
            row.forEach((k, v) -> {
                if (v instanceof Timestamp ts) {
                    one.put(k, ts.toLocalDateTime().format(fmt));
                }
                else if (v instanceof Date date) one.put(k, new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(date));
                else if (v instanceof LocalDateTime ldt) one.put(k, ldt.format(fmt));
                else one.put(k, v);
            });
            safe.add(one);
        }
        return safe;
    }

    /**
     * 是否全部为无实测值。
     */
    public static boolean hasNoMeasuredValue(List<Map<String, Object>> rows) {
        return !rows.isEmpty() && rows.stream().allMatch(
                r -> r.containsKey("value") && r.get("value") == null);
    }

    public static String fillTemplate(String template, Map<String, Object> args) {
        Matcher m = PARAM.matcher(template == null ? "" : template);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String key = m.group(1);
            Object v = args == null ? null : args.get(key);
            if (v == null) {
                return null;
            }
            String safe = String.valueOf(v).replace("'", "''");
            m.appendReplacement(sb, Matcher.quoteReplacement(safe));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /**
     * 执行固定 SQL 工具：填参数 → SqlGuard 校验 → provider 查询
     */
    private String execute(SqlTool tool, Map<String, Object> args) {
        String denied = permissions.denyReason(ToolPermissionRegistry.TOOL_WATER_QUERY);
        if (denied != null) {
            return "{\"error\":\"PERMISSION_DENIED\",\"message\":\"当前账号未开通水文数据查询权限\"}";
        }
        try {
            String sql = fillTemplate(tool.getSqlTemplate(), args);
            if (sql == null) {
                return "{\"error\":\"MISSING_PARAM\",\"message\":\"缺少必需参数\"}";
            }

            SqlGuard.Result guarded = sqlGuard.check(sql);
            if (!guarded.ok()) {
                return "{\"error\":\"SQL_REJECTED\",\"message\":\"" + guarded.reason() + "\"}";
            }

            var rows = provider.query(guarded.sql());
            List<Map<String, Object>> normalized = normalizeRows(rows);
            if (hasNoMeasuredValue(normalized)) {
                return "{\"rows\":[],\"hint\":\"" + NO_VALUE_HINT + "\"}";
            }
            return objectMapper.writeValueAsString(Map.of("rows", normalized));
        } catch (Exception e) {
            log.error("固定SQL工具[{}]执行失败：{}", tool.getName(), e.getMessage());
            return "{\"error\":\"QUERY_FAILED\",\"message\":\"查询失败，请稍后重试\"}";
        }
    }
}
