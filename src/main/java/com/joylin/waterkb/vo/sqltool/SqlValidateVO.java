package com.joylin.waterkb.vo.sqltool;

/**
 * SQL 模板预检出参。
 */
public class SqlValidateVO {
    private boolean ok;
    private String message;
    private String normalized;

    public boolean isOk() {
        return ok;
    }
    public void setOk(boolean ok) {
        this.ok = ok;
    }
    public String getMessage() {
        return message;
    }
    public void setMessage(String message) {
        this.message = message;
    }
    public String getNormalized() {
        return normalized;
    }
    public void setNormalized(String normalized) {
        this.normalized = normalized;
    }
}
