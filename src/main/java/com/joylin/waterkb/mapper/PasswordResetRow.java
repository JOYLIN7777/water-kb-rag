package com.joylin.waterkb.mapper;

/**
 * PasswordResetRow 查询行。
 */
public class PasswordResetRow {

    private Long id;
    private String username;
    private String status;
    private Integer attempts;
    private String requestIp;
    private java.sql.Timestamp requestedAt;
    private String approvedBy;
    private java.sql.Timestamp approvedAt;
    private java.sql.Timestamp expiresAt;
    private java.sql.Timestamp usedAt;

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

    public java.sql.Timestamp getRequestedAt() {
        return requestedAt;
    }

    public void setRequestedAt(java.sql.Timestamp requestedAt) {
        this.requestedAt = requestedAt;
    }

    public String getApprovedBy() {
        return approvedBy;
    }

    public void setApprovedBy(String approvedBy) {
        this.approvedBy = approvedBy;
    }

    public java.sql.Timestamp getApprovedAt() {
        return approvedAt;
    }

    public void setApprovedAt(java.sql.Timestamp approvedAt) {
        this.approvedAt = approvedAt;
    }

    public java.sql.Timestamp getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(java.sql.Timestamp expiresAt) {
        this.expiresAt = expiresAt;
    }

    public java.sql.Timestamp getUsedAt() {
        return usedAt;
    }

    public void setUsedAt(java.sql.Timestamp usedAt) {
        this.usedAt = usedAt;
    }
}
