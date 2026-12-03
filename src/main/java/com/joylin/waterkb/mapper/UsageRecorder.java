package com.joylin.waterkb.mapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.joylin.waterkb.vo.usage.UsageVO.ModelRowVO;
import com.joylin.waterkb.vo.usage.UsageVO.RecordVO;
import com.joylin.waterkb.vo.usage.UsageVO.RecordsVO;
import com.joylin.waterkb.vo.usage.UsageVO.SummaryVO;
import com.joylin.waterkb.vo.usage.UsageVO.TotalsVO;

/**
 * 本地模型用量记录：每次真实调用对话模型后落一条记录。
 */
@Service
public class UsageRecorder {

    private static final Logger log = LoggerFactory.getLogger(UsageRecorder.class);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final UsageMapper mapper;

    public UsageRecorder() { this(null); }

    @Autowired
    public UsageRecorder(UsageMapper mapper) { this.mapper = mapper; }


    /**
     * 记录一次真实模型调用；任何失败都静默吞掉，绝不影响问答主链路
     */
    public void record(String userId, String model, long promptTokens, long completionTokens, long durationMs) {
        record(userId, model, promptTokens, completionTokens, durationMs, null, null);
    }

    /**
     * 记录一次真实模型调用，并带上会话与提问原文。
     */
    public void record(String userId, String model, long promptTokens, long completionTokens,
                       long durationMs, String sessionId, String question) {
        record(userId, model, promptTokens, completionTokens, durationMs, sessionId, question, "default");
    }

    /**
     * tenantId 参与写入，查询时才能按部门过滤（admin 传 null 表示看全库）
     */
    public void record(String userId, String model, long promptTokens, long completionTokens,
                       long durationMs, String sessionId, String question, String tenantId) {
        try {
            mapper.insert(
                    userId == null ? "anonymous" : userId,
                    model == null || model.isBlank() ? "unknown" : model,
                    Math.max(0, promptTokens), Math.max(0, completionTokens), Math.max(0, durationMs),
                    sessionId == null ? "" : sessionId,
                    question == null ? "" : question,
                    tenantId == null || tenantId.isBlank() ? "default" : tenantId);
        } catch (Exception e) {
            // 用量是计费/统计依据：静默吞掉会让用量长期失真且无法排查
            log.error("用量记录写入失败（用户={}, 模型={}, session={}）：{}",
                    userId, model, sessionId, e.getMessage(), e);
        }
    }

    /**
     * 逐次调用明细（用量页钻取用）。
     */
    public List<RecordVO> records(String scope, int limit) {
        return records(scope, limit, null);
    }

    /**
     * admin：按月份(YYYY-MM)或具体日期(YYYY-MM-DD)过滤明细
     */
    public List<RecordVO> recordsByPeriod(String scope, int limit, String month, String date) {
        return records(scope, limit, null, null, month, date);
    }

    /**
     * 部门：按月份/日期过滤本部门明细
     */
    public List<RecordVO> recordsByTenant(String scope, int limit, String tenant, String month, String date) {
        return records(scope, limit, tenant, null, month, date);
    }

    /**
     * 只看某个账号的明细（非 admin 用）
     */
    public List<RecordVO> recordsOfUser(String scope, int limit, String user) {
        return records(scope, limit, null, user, null, null);
    }

    public List<RecordVO> recordsOfUser(String scope, int limit, String user, String month, String date) {
        return records(scope, limit, null, user, month, date);
    }

    /**
     * tenant 非空时只返回本部门明细；admin 传 null 看全库
     */
    public List<RecordVO> records(String scope, int limit, String tenant) {
        return records(scope, limit, tenant, null, null, null);
    }

    private List<RecordVO> records(String scope, int limit, String tenant, String user) {
        return records(scope, limit, tenant, user, null, null);
    }

    /**
     * month=YYYY-MM / date=YYYY-MM-DD；date 优先于 month
     */
    private List<RecordVO> records(String scope, int limit, String tenant, String user,
                                              String month, String date) {
        return records(scope, limit, tenant, user, month, date, null);
    }

    /**
     * 带分页偏移的明细查询；offset 为空时不分页
     */
    private List<RecordVO> records(String scope, int limit, String tenant, String user,
                                              String month, String date, Integer offset) {
        int cap = Math.min(Math.max(limit <= 0 ? 200 : limit, 1), 500);
        LocalDate today = LocalDate.now(ZONE);
        LocalDate from = "month".equalsIgnoreCase(scope) ? today.withDayOfMonth(1) : today;
        java.sql.Timestamp start;
        java.sql.Timestamp end = null;
        try {
            if (date != null && !date.isBlank()) {
                LocalDate d = LocalDate.parse(date.trim());
                start = java.sql.Timestamp.valueOf(d.atStartOfDay(ZONE).toLocalDateTime());
                end = java.sql.Timestamp.valueOf(d.plusDays(1).atStartOfDay(ZONE).toLocalDateTime());
            } else if (month != null && !month.isBlank()) {
                java.time.YearMonth ym = java.time.YearMonth.parse(month.trim());
                start = java.sql.Timestamp.valueOf(ym.atDay(1).atStartOfDay(ZONE).toLocalDateTime());
                end = java.sql.Timestamp.valueOf(ym.plusMonths(1).atDay(1).atStartOfDay(ZONE).toLocalDateTime());
            } else {
                start = java.sql.Timestamp.valueOf(from.atStartOfDay(ZONE).toLocalDateTime());
            }
        } catch (Exception e) {
            // 非法日期参数退回当前 scope 口径，不让坏参数导致接口报错
            start = java.sql.Timestamp.valueOf(from.atStartOfDay(ZONE).toLocalDateTime());
            end = null;
        }
        boolean scoped = tenant != null && !tenant.isBlank();
        boolean byUser = user != null && !user.isBlank();
        try {
            return mapRows(mapper.records(start, end, scoped ? tenant : null,
                    byUser ? user : null, cap, offset));
        } catch (Exception e) {
            log.warn("读取用量明细失败，返回空列表", e);
            return List.of();
        }
    }

    /**
     * 数据库行转前端记录
     */
    private List<RecordVO> mapRows(List<RecordVO> rows) {
        for (RecordVO r : rows) {
            long pt = r.getPromptTokens() == null ? 0L : r.getPromptTokens();
            long ct = r.getCompletionTokens() == null ? 0L : r.getCompletionTokens();
            r.setPromptTokens(pt);
            r.setCompletionTokens(ct);
            r.setTotalTokens(pt + ct);
        }
        return rows;
    }

    /**
     * 本地聚合：今日/本月请求次数与 Token 消耗 + 按模型明细。
     * 返回结构与百炼官方 summary 一致，前端无需区分数据来源。
     */
    public SummaryVO summary() { return summary(null); }

    /**
     * 只看某个账号的汇总（非 admin 用）
     */
    public SummaryVO summaryOfUser(String user) {
        return summary(null, user);
    }

    /**
     * tenant 非空时只统计本部门；admin 传 null 看全库
     */
    public SummaryVO summary(String tenant) {
        return summary(tenant, null);
    }

    private SummaryVO summary(String tenant, String user) {
        LocalDate today = LocalDate.now(ZONE);
        boolean scoped = tenant != null && !tenant.isBlank();
        boolean byUser = user != null && !user.isBlank();
        java.sql.Timestamp todayStart = java.sql.Timestamp.valueOf(today.atStartOfDay(ZONE).toLocalDateTime());
        java.sql.Timestamp monthStart = java.sql.Timestamp.valueOf(today.withDayOfMonth(1).atStartOfDay(ZONE).toLocalDateTime());
        TotalsVO totals = new TotalsVO(
                count(todayStart, scoped ? tenant : null, byUser ? user : null),
                tokens(todayStart, scoped ? tenant : null, byUser ? user : null),
                count(monthStart, scoped ? tenant : null, byUser ? user : null),
                tokens(monthStart, scoped ? tenant : null, byUser ? user : null));

        List<ModelRowVO> models = new ArrayList<>();
        try {
            models.addAll(mapper.modelRows(monthStart, scoped ? tenant : null, byUser ? user : null));
        } catch (Exception e) {
            log.warn("读取按模型用量汇总失败：{}", e.getMessage());
        }

        // 本地口径才有逐条明细（官方只给汇总），前端据此决定"点卡片看明细"是否可用
        return new SummaryVO(totals, models, true, true, null,
                "数据来自本系统的真实调用记录（实时统计）。配置 BAILIAN_WORKSPACE_ID 后可切换为阿里云百炼官方用量。",
                null, null);
    }

    private long count(java.sql.Timestamp start, String tenant, String user) {
        return count(start, null, tenant, user);
    }

    private long count(java.sql.Timestamp start, java.sql.Timestamp end, String tenant, String user) {
        try {
            return mapper.count(start, end, tenant, user);
        } catch (Exception e) {
            log.warn("统计调用次数失败：{}", e.getMessage());
            return 0;
        }
    }

    /**
     * 分页明细：返回当前页记录与符合条件的总数。
     * 筛选口径与 records 一致（month=YYYY-MM / date=YYYY-MM-DD，date 优先）。
     */
    public RecordsVO recordsPage(String scope, int pageNum, int pageSize, String tenant,
                                           String user, String month, String date,
                                           String filterUser, String filterModel) {
        // 上界钳制：pageNum 极大时 (page-1)*size 会 int 溢出为负，PostgreSQL OFFSET 负数报错；
        // 同时防止深分页拖垮数据库。
        int page = Math.min(10000, Math.max(1, pageNum));
        int size = Math.min(200, Math.max(1, pageSize));
        java.sql.Timestamp[] range = timeRange(scope, month, date);
        boolean scoped = tenant != null && !tenant.isBlank();
        boolean byUser = user != null && !user.isBlank();
        String fu = filterUser == null || filterUser.isBlank() ? null : filterUser;
        String fm = filterModel == null || filterModel.isBlank() ? null : filterModel;
        List<RecordVO> rows = mapRows(mapper.records(range[0], range[1],
                scoped ? tenant : null, byUser ? user : null, size, (page - 1) * size, fu, fm));
        long total = mapper.count(range[0], range[1], scoped ? tenant : null, byUser ? user : null, fu, fm);
        return new RecordsVO(rows, total, total, page, size, null, null, null);
    }

    /**
     * 计算筛选条件的起止时间，返回 [start, end]
     */
    private java.sql.Timestamp[] timeRange(String scope, String month, String date) {
        LocalDate today = LocalDate.now(ZONE);
        LocalDate from = "month".equalsIgnoreCase(scope) ? today.withDayOfMonth(1) : today;
        java.sql.Timestamp start;
        java.sql.Timestamp end = null;
        try {
            if (date != null && !date.isBlank()) {
                LocalDate d = LocalDate.parse(date.trim());
                start = java.sql.Timestamp.valueOf(d.atStartOfDay(ZONE).toLocalDateTime());
                end = java.sql.Timestamp.valueOf(d.plusDays(1).atStartOfDay(ZONE).toLocalDateTime());
            } else if (month != null && !month.isBlank()) {
                java.time.YearMonth ym = java.time.YearMonth.parse(month.trim());
                start = java.sql.Timestamp.valueOf(ym.atDay(1).atStartOfDay(ZONE).toLocalDateTime());
                end = java.sql.Timestamp.valueOf(ym.plusMonths(1).atDay(1).atStartOfDay(ZONE).toLocalDateTime());
            } else {
                start = java.sql.Timestamp.valueOf(from.atStartOfDay(ZONE).toLocalDateTime());
            }
        } catch (Exception e) {
            start = java.sql.Timestamp.valueOf(from.atStartOfDay(ZONE).toLocalDateTime());
            end = null;
        }
        return new java.sql.Timestamp[]{start, end};
    }

    private long tokens(java.sql.Timestamp start, String tenant, String user) {
        try {
            return mapper.tokens(start, tenant, user);
        } catch (Exception e) {
            log.warn("统计Token消耗失败：{}", e.getMessage());
            return 0;
        }
    }
}
