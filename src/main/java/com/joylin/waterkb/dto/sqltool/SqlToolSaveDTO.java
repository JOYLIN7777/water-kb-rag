package com.joylin.waterkb.dto.sqltool;

import jakarta.validation.constraints.NotBlank;

/**
 * 固定 SQL 工具新增与修改入参。
 */
public class SqlToolSaveDTO {

    @NotBlank(message = "工具名称不能为空")
    private String name;

    private String description;

    private String paramsJson;

    @NotBlank(message = "SQL 模板不能为空")
    private String sqlTemplate;

    private Boolean enabled;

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
