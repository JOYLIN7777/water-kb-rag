package com.joylin.waterkb.vo.sqltool;

/**
 * 固定 SQL 工具出参。
 */
public class SqlToolVO {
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
