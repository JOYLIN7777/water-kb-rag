package com.joylin.waterkb.vo.system;

import java.util.List;

/**
 * 系统状态出参。
 */
public final class SystemVO {

    private SystemVO() {
    }

    /**
     * 依赖组件状态。
     */
    public record HealthComponentsVO(Boolean es, Boolean db, Boolean redis) {
    }

    /**
     * 综合健康检查结果。
     */
    public record HealthVO(String status, HealthComponentsVO components) {
    }

    /**
     * 可查询的水文表。
     */
    public record SqlTablesVO(String source, List<String> tables) {
    }
}
