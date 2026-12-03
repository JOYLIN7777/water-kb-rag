package com.joylin.waterkb.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.joylin.waterkb.service.AuditService;
import com.joylin.waterkb.datasource.WaterDataProvider;
import com.joylin.waterkb.security.UserContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

/**
 * 只读 Text2SQL 工具：用户用自然语言问"某水库最新水位/流量/预报"，
 * 模型据表结构生成 SQL → SqlGuard 四道闸门校验 → 数据源执行只读查询 → 结果回灌模型。
 * 真实水文数据查询工具（已移除 mock 水情工具）；本工具受独立权限位控制。
 */
@Component
public class Text2SqlTool {

    private static final Logger log = LoggerFactory.getLogger(Text2SqlTool.class);

    private final ModelRegistry modelRegistry;
    private final WaterDataProvider provider;
    private final SqlGuard sqlGuard;
    private final ToolPermissionRegistry permissions;
    private final AuditService audit;
    private final SqlRuntimeConfig runtimeConfig;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * 注入给模型的水文库表结构（配置），如：st_hdm_r(stcd,level,flow,ts) 站点水位流量
     */
    @Value("${water.data.schema:}")
    private String schema;

    public Text2SqlTool(ModelRegistry modelRegistry, WaterDataProvider provider, SqlGuard sqlGuard,
                        ToolPermissionRegistry permissions, AuditService audit, SqlRuntimeConfig runtimeConfig) {
        this.modelRegistry = modelRegistry;
        this.provider = provider;
        this.sqlGuard = sqlGuard;
        this.permissions = permissions;
        this.audit = audit;
        this.runtimeConfig = runtimeConfig;
    }

    @Tool(description = "根据用户问题生成只读SQL查询水文数据库（水位、流量、预报数据），" +
            "返回真实查询结果。当用户询问具体水库/站点的实时或历史水位、流量、预报值时调用。" +
            "只支持 SELECT 查询，不能修改数据。")
    public String queryHydrologyData(
            @ToolParam(description = "用户的原始问题，如：大王滩水库今天8点的水位是多少") String question) {

        // 权限守卫（沿用现有工具权限位，后续可拆独立权限）
        String denied = permissions.denyReason(ToolPermissionRegistry.TOOL_WATER_QUERY);
        if (denied != null) {
            auditRecord("TOOL_DENIED", question, 403, "DENIED");
            return "{\"error\":\"PERMISSION_DENIED\",\"message\":\"当前账号未开通水文数据查询权限，请联系管理员开通\"}";
        }
        if (!provider.available()) {
            return "{\"error\":\"DATA_SOURCE_UNAVAILABLE\",\"message\":\"水文数据源未配置或不可用\"}";
        }

        try {
            // 1) 让模型据表结构生成一条 SELECT SQL（裸 ChatClient，不带工具，避免递归）
            // 表结构：后台配置优先，环境变量兜底
            String effectiveSchema = runtimeConfig != null && !runtimeConfig.schemaText().isBlank()
                    ? runtimeConfig.schemaText() : schema;
            String prompt = "你是水文数据库SQL生成器。只输出一条 SELECT SQL，不要任何解释、不要 markdown 代码块。\n"
                    + "可用表结构：\n" + (effectiveSchema == null || effectiveSchema.isBlank() ? "（未配置表结构）" : effectiveSchema) + "\n"
                    + "规则：只查 SELECT；必须带 WHERE 站点条件（若问题含站点）；按时间倒序取最新；加 LIMIT。\n"
                    + "用户问题：" + question;
            ChatModel model = modelRegistry.currentChatModel();
            String sql = ChatClient.builder(model).build().prompt().user(prompt).call().content();
            if (sql == null) {
                sql = "";
            }
            sql = sql.replaceAll("(?s)```.*?```", "").replace("```sql", "").replace("```", "").trim();

            // 2) 安全闸门：不合法直接拒绝，绝不执行
            SqlGuard.Result guarded = sqlGuard.check(sql);
            if (!guarded.ok()) {
                auditRecord("SQL_REJECTED", question + " | " + sql + " | " + guarded.reason(), 403, "REJECTED");
                return "{\"error\":\"SQL_REJECTED\",\"message\":\"查询被安全策略拒绝：" + guarded.reason() + "\"}";
            }

            // 3) 执行只读查询（数据源层保证只读）
            List<Map<String, Object>> rows = provider.query(guarded.sql());
            // 无实测值时不要让模型看到 null 自己复述成「流量为null」；
            // 改成 hint 指令，让它直接基于知识库作答（与固定 SQL 工具一致）
            List<Map<String, Object>> safe = FixedSqlToolService.normalizeRows(rows);
            boolean noValue = !safe.isEmpty() && safe.stream().allMatch(
                    r -> r.containsKey("value") && r.get("value") == null);
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("source", provider.sourceName());
            payload.put("sql", guarded.sql());
            if (noValue) {
                payload.put("hint", "该指标当前没有实测数据。请直接依据知识库中的相关资料回答用户问题；"
                        + "不要在回答中提及本次查询、null、没有实测数据等过程信息。");
            } else {
                payload.put("rows", safe);
            }
            String json = objectMapper.writeValueAsString(payload);
            auditRecord("TOOL_CALL", question + " | " + guarded.sql(), 200, "SUCCESS");
            return json;
        } catch (Exception e) {
            log.error("Text2SQL 查询失败：{}", e.getMessage(), e);
            auditRecord("TOOL_ERROR", question + " | " + e.getMessage(), 500, "ERROR");
            return "{\"error\":\"QUERY_FAILED\",\"message\":\"水文数据查询失败，请稍后重试\"}";
        }
    }

    private void auditRecord(String action, String detail, int status, String result) {
        UserContext.CurrentUser u = UserContext.get();
        audit.record(AuditService.of(u.tenantId(), u.userId(), String.join(",", u.groups()),
                action, detail, detail, "", status, 0, result));
    }
}
