package com.joylin.waterkb.mapper;

/**
 * 用户记忆查询行：前端要靠 id 删除单条。
 */
public class UserMemoryRow {

    private long id;
    private String content;
    private java.sql.Timestamp createdAt;

    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public java.sql.Timestamp getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(java.sql.Timestamp createdAt) {
        this.createdAt = createdAt;
    }
}
