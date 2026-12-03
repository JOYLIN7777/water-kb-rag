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
     * 组织节点，由 MyBatis 直接映射。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class OrgVO {

        private String key;
        private String name;
        private String parentKey;
        private Boolean builtin;
        private Integer members;
        private Integer membersAll;
        private Integer children;

        public OrgVO() {
        }

        public OrgVO(String key, String name, String parentKey, Boolean builtin,
                     Integer members, Integer membersAll, Integer children) {
            this.key = key;
            this.name = name;
            this.parentKey = parentKey;
            this.builtin = builtin;
            this.members = members;
            this.membersAll = membersAll;
            this.children = children;
        }

        public String getKey() {
            return key;
        }

        public void setKey(String key) {
            this.key = key;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getParentKey() {
            return parentKey;
        }

        public void setParentKey(String parentKey) {
            this.parentKey = parentKey;
        }

        public Boolean getBuiltin() {
            return builtin;
        }

        public void setBuiltin(Boolean builtin) {
            this.builtin = builtin;
        }

        public Integer getMembers() {
            return members;
        }

        public void setMembers(Integer members) {
            this.members = members;
        }

        public Integer getMembersAll() {
            return membersAll;
        }

        public void setMembersAll(Integer membersAll) {
            this.membersAll = membersAll;
        }

        public Integer getChildren() {
            return children;
        }

        public void setChildren(Integer children) {
            this.children = children;
        }
    }

    /**
     * 账号信息。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record UserVO(String username, String displayName, List<String> groups, String tenant,
                         Boolean enabled, String gender, String phone, String avatar) {
    }

    /**
     * 密码重置申请，由 MyBatis 直接映射。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class PasswordResetVO {

        private Long id;
        private String username;
        private String displayName;
        private String status;
        private Integer attempts;
        private String requestIp;
        private Long requestedAt;   // 毫秒时间戳
        private String approvedBy;
        private Long approvedAt;    // 毫秒时间戳
        private Long expiresAt;     // 毫秒时间戳
        private Long usedAt;        // 毫秒时间戳

        public PasswordResetVO() {
        }

        public PasswordResetVO(Long id, String username, String displayName, String status, Integer attempts,
                               String requestIp, Long requestedAt, String approvedBy, Long approvedAt,
                               Long expiresAt, Long usedAt) {
            this.id = id;
            this.username = username;
            this.displayName = displayName;
            this.status = status;
            this.attempts = attempts;
            this.requestIp = requestIp;
            this.requestedAt = requestedAt;
            this.approvedBy = approvedBy;
            this.approvedAt = approvedAt;
            this.expiresAt = expiresAt;
            this.usedAt = usedAt;
        }

        public Long getId() {
            return id;
        }

        public void setId(Long id) {
            this.id = id;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getDisplayName() {
            return displayName;
        }

        public void setDisplayName(String displayName) {
            this.displayName = displayName;
        }

        public String getStatus() {
            return status;
        }

        public void setStatus(String status) {
            this.status = status;
        }

        public Integer getAttempts() {
            return attempts;
        }

        public void setAttempts(Integer attempts) {
            this.attempts = attempts;
        }

        public String getRequestIp() {
            return requestIp;
        }

        public void setRequestIp(String requestIp) {
            this.requestIp = requestIp;
        }

        public Long getRequestedAt() {
            return requestedAt;
        }

        public void setRequestedAt(Long requestedAt) {
            this.requestedAt = requestedAt;
        }

        public String getApprovedBy() {
            return approvedBy;
        }

        public void setApprovedBy(String approvedBy) {
            this.approvedBy = approvedBy;
        }

        public Long getApprovedAt() {
            return approvedAt;
        }

        public void setApprovedAt(Long approvedAt) {
            this.approvedAt = approvedAt;
        }

        public Long getExpiresAt() {
            return expiresAt;
        }

        public void setExpiresAt(Long expiresAt) {
            this.expiresAt = expiresAt;
        }

        public Long getUsedAt() {
            return usedAt;
        }

        public void setUsedAt(Long usedAt) {
            this.usedAt = usedAt;
        }
    }

    /**
     * 角色权限。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RoleVO(String role, String name, List<String> permissions, Boolean builtin) {
    }

    /**
     * 权限节点，由 MyBatis 直接映射。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class PermNodeVO {

        private String code;
        private String name;
        private String nodeType;
        private String module;
        private String description;
        private Boolean builtin;
        private String parentCode;
        private String routePath;
        private Integer orderNum;
        private String icon;

        public PermNodeVO() {
        }

        public PermNodeVO(String code, String name, String nodeType, String module, String description,
                          Boolean builtin, String parentCode, String routePath, Integer orderNum, String icon) {
            this.code = code;
            this.name = name;
            this.nodeType = nodeType;
            this.module = module;
            this.description = description;
            this.builtin = builtin;
            this.parentCode = parentCode;
            this.routePath = routePath;
            this.orderNum = orderNum;
            this.icon = icon;
        }

        public String getCode() {
            return code;
        }

        public void setCode(String code) {
            this.code = code;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getNodeType() {
            return nodeType;
        }

        public void setNodeType(String nodeType) {
            this.nodeType = nodeType;
        }

        public String getModule() {
            return module;
        }

        public void setModule(String module) {
            this.module = module;
        }

        public String getDescription() {
            return description;
        }

        public void setDescription(String description) {
            this.description = description;
        }

        public Boolean getBuiltin() {
            return builtin;
        }

        public void setBuiltin(Boolean builtin) {
            this.builtin = builtin;
        }

        public String getParentCode() {
            return parentCode;
        }

        public void setParentCode(String parentCode) {
            this.parentCode = parentCode;
        }

        public String getRoutePath() {
            return routePath;
        }

        public void setRoutePath(String routePath) {
            this.routePath = routePath;
        }

        public Integer getOrderNum() {
            return orderNum;
        }

        public void setOrderNum(Integer orderNum) {
            this.orderNum = orderNum;
        }

        public String getIcon() {
            return icon;
        }

        public void setIcon(String icon) {
            this.icon = icon;
        }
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
     * 登录审计记录，由 MyBatis 直接映射。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class AuditLogVO {

        @JsonProperty("ts")
        private Object ts;
        @JsonProperty("tenant_id")
        private String tenantId;
        @JsonProperty("user_id")
        private String userId;
        @JsonProperty("groups")
        private String groups;
        @JsonProperty("action")
        private String action;
        @JsonProperty("resource")
        private String resource;
        @JsonProperty("detail")
        private String detail;
        @JsonProperty("ip")
        private String ip;
        @JsonProperty("status")
        private Integer status;
        @JsonProperty("duration_ms")
        private Long durationMs;
        @JsonProperty("result")
        private String result;

        public AuditLogVO() {
        }

        public Object getTs() {
            return ts;
        }

        public void setTs(Object ts) {
            this.ts = ts;
        }

        public String getTenantId() {
            return tenantId;
        }

        public void setTenantId(String tenantId) {
            this.tenantId = tenantId;
        }

        public String getUserId() {
            return userId;
        }

        public void setUserId(String userId) {
            this.userId = userId;
        }

        public String getGroups() {
            return groups;
        }

        public void setGroups(String groups) {
            this.groups = groups;
        }

        public String getAction() {
            return action;
        }

        public void setAction(String action) {
            this.action = action;
        }

        public String getResource() {
            return resource;
        }

        public void setResource(String resource) {
            this.resource = resource;
        }

        public String getDetail() {
            return detail;
        }

        public void setDetail(String detail) {
            this.detail = detail;
        }

        public String getIp() {
            return ip;
        }

        public void setIp(String ip) {
            this.ip = ip;
        }

        public Integer getStatus() {
            return status;
        }

        public void setStatus(Integer status) {
            this.status = status;
        }

        public Long getDurationMs() {
            return durationMs;
        }

        public void setDurationMs(Long durationMs) {
            this.durationMs = durationMs;
        }

        public String getResult() {
            return result;
        }

        public void setResult(String result) {
            this.result = result;
        }
    }
}
