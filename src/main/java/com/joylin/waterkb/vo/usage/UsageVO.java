package com.joylin.waterkb.vo.usage;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 用量统计出参。
 */
public final class UsageVO {

    private UsageVO() {
    }

    /**
     * 汇总指标。
     */
    public record TotalsVO(Long todayRequests, Long todayTokens, Long monthRequests, Long monthTokens) {
    }

    /**
     * 按模型的用量。
     */
    public record ModelRowVO(String model, Long requests, Long inputTokens, Long outputTokens) {
    }

    /**
     * 单次调用记录。
     */
    public record RecordVO(String ts, String user, String model, Long promptTokens, Long completionTokens,
                           Long totalTokens, Long durationMs, String sessionId, String question) {
    }

    /**
     * 用量总览。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SummaryVO(TotalsVO totals, List<ModelRowVO> models, Boolean configured, Boolean localDrill,
                            TotalsVO localTotals, String hint, String scope, String scopeLabel) {
    }

    /**
     * 调用明细分页。
     */
    public record RecordsVO(List<RecordVO> records, Long count, Long total, Integer pageNum, Integer pageSize,
                            String scope, String source, String scopeLabel) {
    }

    /**
     * 汇总指标转换。
     */
    public static TotalsVO totals(Object raw) {
        if (!(raw instanceof Map<?, ?> m)) return null;
        return new TotalsVO(longOf(m.get("todayRequests")), longOf(m.get("todayTokens")),
                longOf(m.get("monthRequests")), longOf(m.get("monthTokens")));
    }

    /**
     * 按模型明细转换。
     */
    public static List<ModelRowVO> modelRows(Object raw) {
        List<ModelRowVO> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m) {
                    out.add(new ModelRowVO(str(m.get("model")), longOf(m.get("requests")),
                            longOf(m.get("inputTokens")), longOf(m.get("outputTokens"))));
                }
            }
        }
        return out;
    }

    /**
     * 调用明细转换。
     */
    public static List<RecordVO> records(Object raw) {
        List<RecordVO> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m) {
                    out.add(new RecordVO(str(m.get("ts")), str(m.get("user")), str(m.get("model")),
                            longOf(m.get("promptTokens")), longOf(m.get("completionTokens")),
                            longOf(m.get("totalTokens")), longOf(m.get("durationMs")),
                            str(m.get("sessionId")), str(m.get("question"))));
                }
            }
        }
        return out;
    }

    public static Long longOf(Object v) {
        return v instanceof Number n ? n.longValue() : null;
    }

    public static Integer intOf(Object v) {
        return v instanceof Number n ? n.intValue() : null;
    }

    private static String str(Object v) {
        return v == null ? null : String.valueOf(v);
    }
}
