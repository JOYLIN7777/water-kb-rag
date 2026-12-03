package com.joylin.waterkb.service;

import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.security.Role;
import com.joylin.waterkb.security.UserContext;
import com.joylin.waterkb.vo.admin.AdminVO.PermNodeVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 权限聚合服务。
 */
@Service
public class PermissionService {

    private static final Logger log = LoggerFactory.getLogger(PermissionService.class);

    private final ToolPermissionRegistry toolRegistry;
    private final RolePermissions rolePermissions;
    private final PermissionCatalog permCatalog;

    public PermissionService(ToolPermissionRegistry toolRegistry, RolePermissions rolePermissions,
                             PermissionCatalog permCatalog) {
        this.toolRegistry = toolRegistry;
        this.rolePermissions = rolePermissions;
        this.permCatalog = permCatalog;
    }

    /**
     * 功能菜单。
     */
    private List<Map<String, Object>> menus() {
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            for (PermNodeVO n : permCatalog.list()) {
                String type = n.getNodeType() == null ? "" : n.getNodeType();
                String route = n.getRoutePath() == null ? "" : n.getRoutePath();
                if (!"menu".equals(type) || route.isEmpty() || "null".equals(route)) {
                    continue;
                }
                String code = n.getCode() == null ? "" : n.getCode();
                List<String> required = (!code.isEmpty() && !"null".equals(code)
                        && !Permission.PROFILE_READ.equals(code)) ? List.of(code) : List.of();
                Map<String, Object> item = menu(n.getName() == null ? code : n.getName(), route, required);
                String parent = n.getParentCode() == null ? "" : n.getParentCode();
                String icon = n.getIcon() == null ? "" : n.getIcon();
                item.put("group", "null".equals(parent) ? "" : parent);
                item.put("icon", "null".equals(icon) ? "" : icon);
                out.add(item);
            }
        } catch (Exception e) {
            log.warn("权限目录读取失败，菜单为空：{}", e.getMessage());
        }
        return out;
    }

    private static Map<String, Object> menu(String name, String href, List<String> permissions) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("href", href);
        m.put("permissions", permissions);
        return m;
    }

    /**
     * 聚合当前用户权限视图。
     */
    public Map<String, Object> currentPermissions() {
        UserContext.CurrentUser u = UserContext.get();
        boolean admin = u.hasGroup(Role.ADMIN);
        boolean anonymous = u.isAnonymous();

        Set<String> owned = rolePermissions.permissionsOf(u);
        List<Map<String, Object>> menus = new ArrayList<>();
        for (Map<String, Object> m : menus()) {
            @SuppressWarnings("unchecked")
            List<String> need = (List<String>) m.get("permissions");
            boolean allowed = need.isEmpty() || need.stream().anyMatch(owned::contains);
            Map<String, Object> item = new LinkedHashMap<>(m);
            item.put("allowed", allowed);
            menus.add(item);
        }

        List<Map<String, Object>> navGroups = new ArrayList<>();
        try {
            for (PermNodeVO n : permCatalog.list()) {
                if (!"directory".equals(n.getNodeType())) {
                    continue;
                }
                String code = n.getCode();
                if (code == null || code.isEmpty() || "null".equals(code)) {
                    continue;
                }
                Map<String, Object> g = new LinkedHashMap<>();
                g.put("code", code);
                g.put("name", n.getName() == null ? code : n.getName());
                g.put("order", n.getOrderNum() == null ? 0 : n.getOrderNum());
                navGroups.add(g);
            }
        } catch (Exception e) {
            log.warn("权限目录读取失败，分组为空：{}", e.getMessage());
        }
        navGroups.sort((a, b) -> Integer.compare(
                ((Number) a.get("order")).intValue(), ((Number) b.get("order")).intValue()));

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("tenant", u.tenantId());
        data.put("tenantIsolated", true);
        data.put("rowLevelScopes", List.of("owner（本人上传）", "allowedGroups（指定组）", "public（公开）"));
        data.put("adminBypass", admin);

        List<Map<String, Object>> tools = anonymous ? List.of() : toolRegistry.listForCurrentUser();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("user", u.userId());
        result.put("groups", u.groups());
        result.put("tenant", u.tenantId());
        result.put("authType", u.authType());
        result.put("anonymous", anonymous);
        result.put("admin", admin);
        result.put("permissions", owned);
        List<String> allPerms = new ArrayList<>();
        try {
            for (PermNodeVO n : permCatalog.list()) {
                String code = n.getCode();
                if (code != null && !code.isEmpty() && !"null".equals(code) && !allPerms.contains(code)) {
                    allPerms.add(code);
                }
            }
        } catch (Exception e) {
            log.warn("权限目录读取失败，全量权限码为空：{}", e.getMessage());
        }
        result.put("allPermissions", allPerms);
        result.put("roleMatrix", rolePermissions.roleMatrix());
        result.put("menus", menus);
        result.put("navGroups", navGroups);
        result.put("data", data);
        result.put("tools", tools);
        return result;
    }
}
