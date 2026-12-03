package com.joylin.waterkb.vo.sqltool;

/**
 * 数据源配置出参。
 */
public class DatasourceVO {
    private String sourceType;
    private String configJson;
    private String schemaText;
    private String allowedTables;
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
