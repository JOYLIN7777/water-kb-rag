package com.joylin.waterkb.model;

/**
 * 数据源配置表实体。
 */
public class SqlDatasource {

    private Long id;
    private String sourceType;
    private String configJson;
    private String schemaText;
    private String allowedTables;
    private Integer maxRows;

    public Long getId() {
        return id;
    }
    public void setId(Long id) {
        this.id = id;
    }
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
