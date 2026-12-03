package com.joylin.waterkb.model;

/**
 * 固定 SQL 工具定义（后台可增删改）。
 * 参数以 JSON 数组描述，SQL 模板用 ${param} 占位。
 */
public class SqlTool {
    private Long id;
    private String name;
    private String description;
    private String paramsJson;
    private String sqlTemplate;
    private Boolean enabled;

    public Long getId() {
        return id;
    }
    public void setId(Long id) {
        this.id = id;
    }
    public String getName() {
        return name;
    }
    public void setName(String name) {
        this.name = name;
    }
    public String getDescription() {
        return description;
    }
    public void setDescription(String description) {
        this.description = description;
    }
    public String getParamsJson() {
        return paramsJson;
    }
    public void setParamsJson(String paramsJson) {
        this.paramsJson = paramsJson;
    }
    public String getSqlTemplate() {
        return sqlTemplate;
    }
    public void setSqlTemplate(String sqlTemplate) {
        this.sqlTemplate = sqlTemplate;
    }
    public Boolean getEnabled() {
        return enabled;
    }
    public void setEnabled(Boolean enabled) {
        this.enabled = enabled;
    }
}
