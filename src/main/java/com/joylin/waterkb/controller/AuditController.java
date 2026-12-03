package com.joylin.waterkb.controller;

import com.joylin.waterkb.service.AuditService;
import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.service.RolePermissions;
import com.joylin.waterkb.security.RequirePermission;
import com.joylin.waterkb.security.UserContext;
import com.joylin.waterkb.vo.AuditLogsVO;
import com.joylin.waterkb.vo.AuditStatsVO;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import io.swagger.v3.oas.annotations.Operation;

/**
 * 审计查询端点。
 */
@RestController
@RequestMapping("/api/audit")
@RequirePermission(Permission.AUDIT_READ)
public class AuditController {

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final AuditService audit;
    private final RolePermissions rolePermissions;

    public AuditController(AuditService audit, RolePermissions rolePermissions) {
        this.audit = audit;
        this.rolePermissions = rolePermissions;
    }

    /**
     * 审计日志可见范围判断。
     */
    private boolean isAuditDepartment(UserContext.CurrentUser user) {
        return rolePermissions.permissionsOf(user).contains(Permission.AUDIT_READ);
    }

    /**
     * 审计日志列表。
     */
    @Operation(summary = "审计日志列表。")
    @GetMapping("/logs")
    public AuditLogsVO logs(@RequestParam(required = false, defaultValue = "100") int limit) {
        String tenant = UserContext.get().tenantId();
        boolean all = isAuditDepartment(UserContext.get());
        return new AuditLogsVO(tenant, all ? "all" : "tenant",
                all ? audit.recentAll(limit) : audit.recent(tenant, limit));
    }

    /**
     * 日志导出：type=login（登录日志）/ operation（操作日志），服务端最多导出 5000 条。
     * 页面上的前端导出只覆盖已加载的 500 条，这里给合规归档用完整数据。
     */
    @Operation(summary = "日志导出：type=login（登录日志）/ operation（操作日志），服务端最多导出 5000 条。")
    @GetMapping(value = "/logs/export", produces = "text/csv;charset=UTF-8")
    public ResponseEntity<byte[]> export(@RequestParam(defaultValue = "all") String type) {
        String kind = "login".equals(type) ? "login" : "operation";
        boolean all = isAuditDepartment(UserContext.get());
        List<Map<String, Object>> rows = audit.export(UserContext.get().tenantId(), all, kind, 5000);
        String csv = toCsv(rows);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType("text/csv;charset=UTF-8"));
        headers.set(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=\"" + (kind.equals("login") ? "login-log" : "operation-log")
                        + "-" + LocalDate.now() + ".csv\"");
        return ResponseEntity.ok().headers(headers)
                .body(("\ufeff" + csv).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * CSV转义。
     */
    private String toCsv(List<Map<String, Object>> rows) {
        String[] keys = {"时间", "部门", "账号", "角色组", "动作", "资源", "状态", "耗时(ms)", "结果", "来源IP", "详情"};
        String[] fields = {"ts", "tenant_id", "user_id", "groups", "action", "resource",
                "status", "duration_ms", "result", "ip", "detail"};
        StringBuilder sb = new StringBuilder(String.join(",", keys)).append('\n');
        for (Map<String, Object> row : rows) {
            List<String> cells = new ArrayList<>();
            for (String f : fields) {
                String v = "ts".equals(f) ? formatTs(row.get(f))
                        : String.valueOf(row.getOrDefault(f, ""));
                cells.add('"' + v.replace("\"", "\"\"") + '"');
            }
            sb.append(String.join(",", cells)).append('\n');
        }
        return sb.toString();
    }

    private static String formatTs(Object v) {
        if (v instanceof Timestamp ts) {
            return ts.toLocalDateTime().format(DATE_TIME);
        }
        return v == null ? "" : String.valueOf(v);
    }

    /**
     * 审计统计。
     */
    @Operation(summary = "审计统计。")
    @GetMapping("/stats")
    public AuditStatsVO stats() {
        String tenant = UserContext.get().tenantId();
        boolean all = isAuditDepartment(UserContext.get());
        Map<String, Object> s = all ? audit.statsAll() : audit.stats(tenant);
        return new AuditStatsVO(tenant, all ? "all" : "tenant",
                asLong(s.get("total")), asLong(s.get("denied")), asLong(s.get("errors")));
    }

    private static Long asLong(Object v) {
        return v instanceof Number n ? n.longValue() : 0L;
    }
}
