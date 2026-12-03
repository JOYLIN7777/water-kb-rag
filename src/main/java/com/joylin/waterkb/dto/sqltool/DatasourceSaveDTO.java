package com.joylin.waterkb.dto.sqltool;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * 数据源配置新增与修改入参。
 */
public class DatasourceSaveDTO {

    @NotBlank(message = "数据源类型不能为空")
    private String sourceType;

    private String configJson;

    private String schemaText;

    private String allowedTables;

    @NotNull(message = "最大返回行数不能为空")
    private Integer maxRows;

    public String getSourceType() {
        return sourceType;
    }
    public void setSourceType(String sourceType) {
        this.sourceType = sourceType;
    }
    public String getConfigJson() {
        return configJson;
    }
    public void setConfigJson(String configJson) {
        this.configJson = configJson;
    }
    public String getSchemaText() {
        return schemaText;
    }
    public void setSchemaText(String schemaText) {
        this.schemaText = schemaText;
    }
    public String getAllowedTables() {
        return allowedTables;
    }
    public void setAllowedTables(String allowedTables) {
        this.allowedTables = allowedTables;
    }
    public Integer getMaxRows() {
        return maxRows;
    }
    public void setMaxRows(Integer maxRows) {
        this.maxRows = maxRows;
    }
}
