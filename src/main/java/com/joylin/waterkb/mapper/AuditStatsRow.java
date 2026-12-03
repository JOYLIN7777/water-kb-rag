package com.joylin.waterkb.mapper;

/**
 * AuditStatsRow 查询行。
 */
public class AuditStatsRow {

    private Long total;
    private Long denied;
    private Long errors;

    public Long getTotal() {
        return total;
    }

    public void setTotal(Long total) {
        this.total = total;
    }

    public Long getDenied() {
        return denied;
    }

    public void setDenied(Long denied) {
        this.denied = denied;
    }

    public Long getErrors() {
        return errors;
    }

    public void setErrors(Long errors) {
        this.errors = errors;
    }
}
