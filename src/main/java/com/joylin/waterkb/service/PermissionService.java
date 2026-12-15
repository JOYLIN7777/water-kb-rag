package com.joylin.waterkb.service;

import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.security.Role;
import com.joylin.waterkb.security.UserContext;
import com.joylin.waterkb.vo.admin.AdminVO.PermNodeVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
     * 聚合当前用户权限视图。
     */
    public Map<String, Object> currentPermissions() {
        UserContext.CurrentUser u = UserContext.get();
        boolean admin = u.hasGroup(Role.ADMIN);
        boolean anonymous = u.isAnonymous();
        Set<String> owned = rolePermissions.permissionsOf(u);

        List<PermNodeVO> nodes;
        try {
            nodes = permCatalog.list();
        } catch (Exception e) {
            log.warn("权限目录读取失败，菜单为空：{}", e.getMessage());
            nodes = List.of();
        }

        // 菜单：type=menu 且配置了路由；allowed 由当前用户实际拥有的权限码计算
        List<Map<String, Object>> menus = new ArrayList<>();
        Set<String> allowedGroups = new LinkedHashSet<>();
        for (PermNodeVO n : nodes) {
            String type = n.getNodeType() == null ? "" : n.getNodeType();
            String route = n.getRoutePath() == null ? "" : n.getRoutePath();
            if (!"menu".equals(type) || route.isEmpty() || "null".equals(route)) {
                continue;
            }
            String code = n.getCode() == null ? "" : n.getCode();
            List<String> required = (!code.isEmpty() && !"null".equals(code)
                    && !Permission.PROFILE_READ.equals(code)) ? List.of(code) : List.of();
            boolean allowed = required.isEmpty() || required.stream().anyMatch(owned::contains);
            Map<String, Object> item = menu(n.getName() == null ? code : n.getName(), route, required);
            String parent = n.getParentCode() == null ? "" : n.getParentCode();
            String icon = n.getIcon() == null ? "" : n.getIcon();
            item.put("group", "null".equals(parent) ? "" : parent);
            item.put("icon", "null".equals(icon) ? "" : icon);
            item.put("allowed", allowed);
            menus.add(item);
            if (allowed && !"null".equals(parent) && !parent.isEmpty()) {
                allowedGroups.add(parent);
            }
        }

        // 分组（目录）本身没有权限码：按「其下是否有当前用户可见的菜单」推导可见性，
        // 并把允许分组的祖先目录一并带上，未授权的分组不下发给前端
        Map<String, String> parentOf = new HashMap<>();
        for (PermNodeVO n : nodes) {
            parentOf.put(n.getCode(), n.getParentCode() == null ? "" : n.getParentCode());
        }
        Set<String> visibleGroups = new LinkedHashSet<>();
        for (String g : allowedGroups) {
            String cur = g;
            int guard = 0;
            while (cur != null && !cur.isEmpty() && guard++ < 16) {
                if (!visibleGroups.add(cur)) {
                    break;
                }
                cur = parentOf.getOrDefault(cur, "");
            }
        }

        List<Map<String, Object>> navGroups = new ArrayList<>();
        for (PermNodeVO n : nodes) {
            if (!"directory".equals(n.getNodeType())) {
                continue;
            }
            String code = n.getCode();
            if (code == null || code.isEmpty() || "null".equals(code) || !visibleGroups.contains(code)) {
                continue;
            }
            Map<String, Object> g = new LinkedHashMap<>();
            g.put("code", code);
            g.put("name", n.getName() == null ? code : n.getName());
            g.put("order", n.getOrderNum() == null ? 0 : n.getOrderNum());
            navGroups.add(g);
        }
        navGroups.sort((a, b) -> Integer.compare(
                ((Number) a.get("order")).intValue(), ((Number) b.get("order")).intValue()));

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("tenant", u.tenantId());
        data.put("tenantIsolated", true);
        data.put("rowLevelScopes", List.of("owner（本人上传）", "allowedGroups（指定组）", "public（公开）"));
        data.put("adminBypass", admin);

        List<Map<String, Object>> tools = anonymous ? List.of() : toolRegistry.listForCurrentUser();

        List<String> allPerms = new ArrayList<>();
        for (PermNodeVO n : nodes) {
            String code = n.getCode();
            if (code != null && !code.isEmpty() && !"null".equals(code) && !allPerms.contains(code)) {
                allPerms.add(code);
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("user", u.userId());
        result.put("groups", u.groups());
        result.put("tenant", u.tenantId());
        result.put("authType", u.authType());
        result.put("anonymous", anonymous);
        result.put("admin", admin);
        result.put("permissions", owned);
        result.put("allPermissions", allPerms);
        // 角色中文名对所有登录用户下发（仅用于显示）；角色权限明细只给管理员
        result.put("roleNames", rolePermissions.roleNames());
        result.put("roleMatrix", admin ? rolePermissions.roleMatrix() : List.of());
        result.put("menus", menus);
        result.put("navGroups", navGroups);
        result.put("data", data);
        result.put("tools", tools);
        return result;
    }

    private static Map<String, Object> menu(String name, String href, List<String> permissions) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("href", href);
        m.put("permissions", permissions);
        return m;
    }
}
