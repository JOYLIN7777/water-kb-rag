package com.joylin.waterkb.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.security.RequirePermission;
import com.joylin.waterkb.service.RolePermissions;
import com.joylin.waterkb.security.UserContext;
import com.joylin.waterkb.mapper.UsageRecorder;
import com.joylin.waterkb.vo.usage.UsageVO;
import com.joylin.waterkb.vo.usage.UsageVO.ModelRowVO;
import com.joylin.waterkb.vo.usage.UsageVO.RecordVO;
import com.joylin.waterkb.vo.usage.UsageVO.RecordsVO;
import com.joylin.waterkb.vo.usage.UsageVO.SummaryVO;
import com.joylin.waterkb.vo.usage.UsageVO.TotalsVO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;

/**
 * 用量统计：对接阿里云百炼官方 /api/v1/agentstudio/usage/summary 接口。
 */
@RestController
@RequestMapping("/api/usage")
@RequirePermission(Permission.USAGE_READ)
public class UsageController {

    private static final DateTimeFormatter RFC3339 =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'+08:00'");
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final ObjectMapper mapper;
    private final HttpClient http;
    private final String apiKey;
    private final String workspaceId;
    private final String region;
    private final UsageRecorder recorder;
    private final RolePermissions rolePermissions;

    public UsageController(ObjectMapper mapper,
                           @Value("${usage.bailian.workspace-id:${BAILIAN_WORKSPACE_ID:}}") String workspaceId,
                           @Value("${usage.bailian.region:cn-beijing}") String region,
                           UsageRecorder recorder, RolePermissions rolePermissions) {
        this.mapper = mapper;
        this.apiKey = System.getenv("AI_API_KEY");
        this.workspaceId = workspaceId == null ? "" : workspaceId.trim();
        this.region = region == null || region.isBlank() ? "cn-beijing" : region.trim();
        this.recorder = recorder;
        this.rolePermissions = rolePermissions;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    /**
     * 今日 / 本月请求次数与 Token 消耗，以及按模型明细。
     */
    @GetMapping("/summary")
    public SummaryVO summary() {
        // admin 看全库；有后台用量页权限的看本部门；普通用户只看自己
        boolean admin = rolePermissions.permissionsOf(UserContext.get()).contains(Permission.ADMIN_ACCESS);
        boolean dept = rolePermissions.permissionsOf(UserContext.get()).contains("usage:read");
        Map<String, Object> local = admin ? recorder.summary(null)
                : dept ? recorder.summary(UserContext.get().tenantId())
                : recorder.summaryOfUser(UserContext.get().userId());
        String scope = admin ? "all" : dept ? "department" : "self";
        String scopeLabel = admin ? "全部账号" : dept ? "本部门" : "仅本人";
        TotalsVO localTotals = UsageVO.totals(local.get("totals"));
        List<ModelRowVO> localModels = UsageVO.modelRows(local.get("models"));
        String localHint = (String) local.get("hint");
        // 未配置官方工作空间：直接用本地真实调用记录
        if (workspaceId.isBlank() || apiKey == null || apiKey.isBlank()) {
            return new SummaryVO(localTotals, localModels, true, true, null, localHint, scope, scopeLabel);
        }

        try {
            LocalDate today = LocalDate.now(ZONE);
            // 两次官方 API 并发（各 15s 超时）：串行时打开用量页最长阻塞 30s
            var dayFuture = CompletableFuture.supplyAsync(() -> {
                try {
                    return call(range(today.atStartOfDay(ZONE), today.plusDays(1).atStartOfDay(ZONE), "day"));
                } catch (Exception e) { throw new CompletionException(e); }
            });
            var monthFuture = CompletableFuture.supplyAsync(() -> {
                try {
                    return call(range(today.withDayOfMonth(1).atStartOfDay(ZONE),
                            today.plusMonths(1).withDayOfMonth(1).atStartOfDay(ZONE), "month"));
                } catch (Exception e) { throw new CompletionException(e); }
            });
            JsonNode day = dayFuture.get(20, TimeUnit.SECONDS);
            JsonNode month = monthFuture.get(20, TimeUnit.SECONDS);

            Map<String, Object> dayTotals = new LinkedHashMap<>();
            accumulate(dayTotals, day);
            Map<String, Object> monthTotals = new LinkedHashMap<>();
            accumulate(monthTotals, month);
            long officialMonthRequests = asLong(monthTotals.get("requests"));

            // 官方有数据才用官方口径（工作空间级，含控制台等全部调用，适合与阿里云账单对账）
            if (officialMonthRequests > 0) {
                TotalsVO totals = new TotalsVO(UsageVO.longOf(dayTotals.get("requests")),
                        UsageVO.longOf(dayTotals.get("tokens")),
                        UsageVO.longOf(monthTotals.get("requests")),
                        UsageVO.longOf(monthTotals.get("tokens")));
                return new SummaryVO(totals, modelRows(month), true, null, localTotals,
                        "数据来自阿里云百炼官方用量（工作空间级，含全部来源，可能有分钟级延迟）；本系统的真实调用记录见上方对照。",
                        "workspace", "工作空间全部来源（官方口径）");
            }

            // 官方返回 0：口径不含兼容模式直连调用，以本地记录为准并说明原因
            return new SummaryVO(localTotals, localModels, true, true, null,
                    "阿里云百炼官方用量当前为 0（其口径只统计工作空间内的 Agent 调用，不含本系统的兼容模式直连调用），以下为本系统的真实调用记录。",
                    scope, scopeLabel);
        } catch (Exception e) {
            // 官方接口异常时降级为本地记录，避免整页空白
            return new SummaryVO(localTotals, localModels, true, true, null,
                    "官方用量暂时不可用（" + safeMessage(e) + "），已切换为本系统调用记录。", scope, scopeLabel);
        }
    }

    /**
     * 逐次调用明细：把「今日/本月消耗」钻取到每一次问答。
     */
    @GetMapping("/records")
    public RecordsVO records(@RequestParam(defaultValue = "today") String scope,
                             @RequestParam(defaultValue = "200") int limit,
                             @RequestParam(required = false) String month,
                             @RequestParam(required = false) String date,
                             @RequestParam(defaultValue = "1") int pageNum,
                             @RequestParam(required = false) Integer pageSize,
                             @RequestParam(required = false) String filterUser,
                             @RequestParam(required = false) String filterModel) {
        boolean admin = rolePermissions.permissionsOf(UserContext.get()).contains(Permission.ADMIN_ACCESS);
        boolean dept = rolePermissions.permissionsOf(UserContext.get()).contains("usage:read");
        String tenant = dept ? UserContext.get().tenantId() : null;
        String user = admin || dept ? null : UserContext.get().userId();
        String scopeKey = admin ? "all" : dept ? "department" : "self";
        String scopeLabel = admin ? "全部账号" : dept ? "本部门" : "仅本人";

        List<RecordVO> rows;
        Long total;
        Integer page;
        Integer size;
        // 前端传 pageSize 时走数据库分页；否则保持旧接口行为（取 limit 条）
        if (pageSize != null) {
            Map<String, Object> paged = recorder.recordsPage(scope, pageNum, pageSize, tenant, user, month, date,
                    filterUser, filterModel);
            rows = UsageVO.records(paged.get("records"));
            total = UsageVO.longOf(paged.get("total"));
            page = UsageVO.intOf(paged.get("pageNum"));
            size = UsageVO.intOf(paged.get("pageSize"));
        } else {
            List<Map<String, Object>> raw = admin ? recorder.recordsByPeriod(scope, limit, month, date)
                    : dept ? recorder.recordsByTenant(scope, limit, tenant, month, date)
                    : recorder.recordsOfUser(scope, limit, user, month, date);
            rows = UsageVO.records(raw);
            total = (long) raw.size();
            page = 1;
            size = limit;
        }
        return new RecordsVO(rows, total, total, page, size, scopeKey, "local", scopeLabel);
    }

    private long asLong(Object v) {
        if (v instanceof Number n) return n.longValue();
        try { return Long.parseLong(String.valueOf(v)); } catch (Exception e) { return 0L; }
    }

    /**

     * 构造官方接口要求的 RFC3339 时间范围请求体

     */
    private Map<String, Object> range(ZonedDateTime start, ZonedDateTime end, String granularity) {
        Map<String, Object> tr = new LinkedHashMap<>();
        tr.put("start_time", start.format(RFC3339));
        tr.put("end_time", end.format(RFC3339));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("dimension", "workspace");
        body.put("time_range", tr);
        body.put("granularity", granularity);
        return body;
    }

    /**

     * 调用官方接口并取出 data.usage 节点

     */
    private JsonNode call(Map<String, Object> body) throws Exception {
        String url = "https://" + workspaceId + "." + region + ".maas.aliyuncs.com/api/v1/agentstudio/usage/summary";
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) {
            throw new IllegalStateException("HTTP " + resp.statusCode());
        }
        JsonNode root = mapper.readTree(resp.body());
        return root.path("data").path("usage");
    }

    /**

     * 从 usage.total 提取请求次数与总 Token，写入目标 Map

     */
    private void accumulate(Map<String, Object> out, JsonNode usage) {
        JsonNode total = usage.path("total");
        out.put("requests", value(total, "model_call_count"));
        out.put("tokens", value(total, "total_tokens"));
    }

    private long value(JsonNode node, String field) {
        JsonNode v = node.path(field).path("value");
        return v.isNumber() ? v.asLong() : 0L;
    }

    /**

     * 按模型汇总明细

     */
    private List<ModelRowVO> modelRows(JsonNode usage) {
        List<ModelRowVO> rows = new ArrayList<>();
        JsonNode models = usage.path("models");
        if (!models.isArray()) return rows;
        for (JsonNode m : models) {
            JsonNode u = m.path("usage");
            rows.add(new ModelRowVO(m.path("model_name").asText("未知模型"),
                    value(u, "call_count"), value(u, "input_tokens"), value(u, "output_tokens")));
        }
        rows.sort((a, b) -> Long.compare(b.requests(), a.requests()));
        return rows;
    }

    /**

     * 错误信息只回传简短原因，避免把 API Key 或响应正文泄露到前端

     */
    private String safeMessage(Exception e) {
        String msg = e.getMessage();
        if (msg == null || msg.isBlank()) return "接口调用失败";
        return msg.length() > 120 ? msg.substring(0, 120) : msg;
    }
}
