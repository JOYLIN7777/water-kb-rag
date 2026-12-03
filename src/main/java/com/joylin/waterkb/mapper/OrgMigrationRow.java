package com.joylin.waterkb.mapper;

import java.sql.Timestamp;

/**
 * 组织迁移任务行。
 */
public class OrgMigrationRow {

    private Long id;
    private String fromTenant;
    private String toTenant;
    private String status;
    private Integer attempts;
    private Long movedDocs;
    private String lastError;
    private Timestamp createdAt;
    private Timestamp updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getFromTenant() {
        return fromTenant;
    }

    public void setFromTenant(String fromTenant) {
        this.fromTenant = fromTenant;
    }

    public String getToTenant() {
        return toTenant;
    }

    public void setToTenant(String toTenant) {
        this.toTenant = toTenant;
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

    public Long getMovedDocs() {
        return movedDocs;
    }

    public void setMovedDocs(Long movedDocs) {
        this.movedDocs = movedDocs;
    }

    public String getLastError() {
        return lastError;
    }

    public void setLastError(String lastError) {
        this.lastError = lastError;
    }

    public Timestamp getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Timestamp createdAt) {
        this.createdAt = createdAt;
    }

    public Timestamp getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Timestamp updatedAt) {
        this.updatedAt = updatedAt;
    }
}
