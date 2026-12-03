package com.joylin.waterkb.vo.admin;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * 后台管理出参。
 */
public final class AdminVO {

    private AdminVO() {
    }

    /**
     * 组织节点。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record OrgVO(String key, String name, String parentKey, Boolean builtin,
                        Integer members, Integer membersAll, Integer children) {
    }

    /**
     * 账号信息。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record UserVO(String username, String displayName, List<String> groups, String tenant,
                         Boolean enabled, String gender, String phone, String avatar) {
    }

    /**
     * 密码重置申请。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PasswordResetVO(Long id, String username, String displayName, String status,
                                  Integer attempts, String requestIp, Long requestedAt,
                                  String approvedBy, Long approvedAt, Long expiresAt, Long usedAt) {
    }

    /**
     * 角色权限。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RoleVO(String role, String name, List<String> permissions, Boolean builtin) {
    }

    /**
     * 权限节点。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PermNodeVO(String code, String name, String nodeType, String module, String description,
                             Boolean builtin, String parentCode, String routePath, Integer orderNum, String icon) {
    }

    /**
     * 页面权限发现结果。
     */
    public record PermDiscoverVO(List<String> added, Integer updated) {
    }

    /**
     * 权限清单对账结果。
     */
    public record PermSyncVO(List<String> added, List<String> updated, List<String> retired) {
    }

    /**
     * 登录审计记录。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AuditLogVO(
            @JsonProperty("ts") Object ts,
            @JsonProperty("tenant_id") String tenantId,
            @JsonProperty("user_id") String userId,
            @JsonProperty("groups") String groups,
            @JsonProperty("action") String action,
            @JsonProperty("resource") String resource,
            @JsonProperty("detail") String detail,
            @JsonProperty("ip") String ip,
            @JsonProperty("status") Integer status,
            @JsonProperty("duration_ms") Long durationMs,
            @JsonProperty("result") String result) {
    }
}
