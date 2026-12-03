package com.joylin.waterkb.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 只读 Text2SQL 的安全闸门：模型生成的 SQL 必须过这一关才允许执行。
 * 四道检查：语句类型 / 危险关键字 / 表名白名单 / 强制 LIMIT。
 * 纯字符串处理，无副作用，便于单测。
 */
@Component
public class SqlGuard {

    /**
     * 环境变量兜底（后台配置为第一优先）
     */
    @Value("${water.data.allowed-tables:}")
    private String allowedTablesRaw;

    @Value("${water.data.max-rows:200}")
    private int maxRows;

    /**
     * 后台管理配置（DB），优先于环境变量
     */
    private final SqlRuntimeConfig runtime;

    public SqlGuard(SqlRuntimeConfig runtime) {
        this.runtime = runtime;
    }
    /**
     * 单测用：不接数据库，直接用环境变量/反射注入
     */
    public SqlGuard() {
        this(null);
    }

    private static final Pattern SQL_COMMENT = Pattern.compile("(--[^\\n]*|/\\*[\\s\\S]*?\\*/)");
    private static final Pattern FROM_TABLE = Pattern.compile(
            "\\b(?:from|join)\\s+([A-Za-z_][A-Za-z0-9_.]*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern LIMIT_N = Pattern.compile("\\blimit\\s+(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final List<String> FORBIDDEN = List.of(
            "insert", "update", "delete", "drop", "alter", "create", "truncate",
            "grant", "revoke", "union", "into", "execute", "call");

    public static class Result {
        private final boolean ok;
        private final String sql;
        private final String reason;

        private Result(boolean ok, String sql, String reason) {
            this.ok = ok; this.sql = sql; this.reason = reason;
        }
        public static Result pass(String sql) {
            return new Result(true, sql, "");
        }
        public static Result deny(String reason) {
            return new Result(false, "", reason);
        }
        public boolean ok() {
            return ok;
        }
        public String sql() {
            return sql;
        }
        public String reason() {
            return reason;
        }
    }

    /**
     * 校验并规范化 SQL：通过返回可信 SQL，否则返回拒绝原因
     */
    public Result check(String rawSql) {
        if (rawSql == null || rawSql.isBlank()) {
            return Result.deny("SQL 为空");
        }

        // 去注释后再判断，防止用注释藏危险语句
        String sql = SQL_COMMENT.matcher(rawSql).replaceAll(" ").trim();
        String lower = sql.toLowerCase(Locale.ROOT);

        // ① 只能是单条 SELECT
        if (!lower.startsWith("select")) {
            return Result.deny("仅支持 SELECT 查询");
        }
        if (lower.indexOf(';') >= 0 && lower.indexOf(';') < lower.length() - 1) {
            return Result.deny("不支持多条语句");
        }
        String noSemi = sql.endsWith(";") ? sql.substring(0, sql.length() - 1).trim() : sql;

        // ② 危险关键字（用词边界匹配，避免误伤字段名）
        for (String kw : FORBIDDEN) {
            if (Pattern.compile("\\b" + kw + "\\b", Pattern.CASE_INSENSITIVE).matcher(noSemi).find()) {
                return Result.deny("包含不允许的操作：" + kw.toUpperCase());
            }
        }

        // ③ 表名白名单
        Set<String> allowed = allowedTables();
        if (!allowed.isEmpty()) {
            Matcher m = FROM_TABLE.matcher(noSemi);
            while (m.find()) {
                String table = m.group(1).toLowerCase(Locale.ROOT);
                int dot = table.lastIndexOf('.');
                if (dot >= 0) {
                    table = table.substring(dot + 1);  // 去掉 schema 前缀
                }
                if (!allowed.contains(table)) {
                    return Result.deny("表 " + table + " 不在可查询范围");
                }
            }
        }

        // ④ 强制 LIMIT（后台配置优先）
        int limit = runtime != null && runtime.maxRows() > 0 ? runtime.maxRows() : maxRows;
        Matcher lim = LIMIT_N.matcher(noSemi);
        String withLimit;
        if (lim.find()) {
            int n = Integer.parseInt(lim.group(1));
            if (n > limit) {
                withLimit = lim.replaceFirst("LIMIT " + limit);
            } else {
                withLimit = noSemi;
            }
        } else {
            withLimit = noSemi + " LIMIT " + limit;
        }
        return Result.pass(withLimit);
    }

    private Set<String> allowedTables() {
        // 后台配置优先；未配置再用环境变量
        String raw = runtime != null && !runtime.allowedTables().isBlank()
                ? runtime.allowedTables() : allowedTablesRaw;
        if (raw == null || raw.isBlank()) {
            return Set.of();
        }
        Set<String> set = new LinkedHashSet<>();
        Arrays.stream(raw.split(","))
                .map(String::trim).filter(s -> !s.isEmpty())
                .map(s -> s.toLowerCase(Locale.ROOT)).forEach(set::add);
        return set;
    }
}
