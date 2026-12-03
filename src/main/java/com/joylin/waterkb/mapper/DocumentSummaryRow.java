package com.joylin.waterkb.mapper;

/**
 * 文档清单行。
 */
public class DocumentSummaryRow {

    private String fileName;
    private String displayName;
    private Integer chunks;
    private String uploadedAt;
    private String ownerUser;
    private String tenantId;
    private Boolean visibleSubtree;

    public String getFileName() {
        return fileName;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public Integer getChunks() {
        return chunks;
    }

    public void setChunks(Integer chunks) {
        this.chunks = chunks;
    }

    public String getUploadedAt() {
        return uploadedAt;
    }

    public void setUploadedAt(String uploadedAt) {
        this.uploadedAt = uploadedAt;
    }

    public String getOwnerUser() {
        return ownerUser;
    }

    public void setOwnerUser(String ownerUser) {
        this.ownerUser = ownerUser;
    }

    public String getTenantId() {
        return tenantId;
    }

    public void setTenantId(String tenantId) {
        this.tenantId = tenantId;
    }

    public Boolean getVisibleSubtree() {
        return visibleSubtree;
    }

    public void setVisibleSubtree(Boolean visibleSubtree) {
        this.visibleSubtree = visibleSubtree;
    }
}
