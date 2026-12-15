package com.joylin.waterkb.service;

import com.joylin.waterkb.common.exception.BizException;
import com.joylin.waterkb.mapper.PermissionNodeMapper;
import com.joylin.waterkb.mapper.SchemaSeedMapper;
import com.joylin.waterkb.security.UserContext;
import com.joylin.waterkb.vo.admin.AdminVO.PermNodeVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 菜单权限语义与节点维护规则测试。
 */
class PermissionSemanticsTest {

    private static PermNodeVO node(String code, String type, String parent, String route) {
        PermNodeVO n = new PermNodeVO();
        n.setCode(code);
        n.setName(code);
        n.setNodeType(type);
        n.setParentCode(parent);
        n.setRoutePath(route);
        n.setOrderNum(0);
        return n;
    }

    private static PermissionCatalog catalog(PermissionNodeMapper mapper, List<PermNodeVO> nodes) {
        when(mapper.listAll()).thenReturn(nodes);
        return new PermissionCatalog(mapper, mock(SchemaSeedMapper.class));
    }

    @DisplayName("内置节点只能改显示信息，不能改路由/层级/类型")
    @Test
    void builtinNodeUpdateOnlyTouchesDisplayFields() {
        PermissionNodeMapper mapper = mock(PermissionNodeMapper.class);
        when(mapper.exists("chat:use")).thenReturn(true);
        when(mapper.isBuiltin("chat:use")).thenReturn(true);
        PermissionCatalog c = catalog(mapper, List.of());

        c.update("chat:use", "新名称", "btn", "", "新说明", "hack:root", "/hack.html", 99);

        verify(mapper).updateBuiltin("chat:use", "新名称", "", "新说明", 99);
        verify(mapper, never()).update(anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyInt());
    }

    @DisplayName("上级节点选择自己的子孙节点会被拒绝（防成环）")
    @Test
    void parentCycleRejected() {
        PermissionNodeMapper mapper = mock(PermissionNodeMapper.class);
        when(mapper.exists("a:read")).thenReturn(true);
        when(mapper.isBuiltin("a:read")).thenReturn(false);
        PermissionCatalog c = catalog(mapper, List.of(
                node("a:read", "menu", "", "/a.html"),
                node("a:child", "menu", "a:read", "/a-child.html"),
                node("a:grand", "btn", "a:child", "")));

        BizException ex = assertThrows(BizException.class,
                () -> c.update("a:read", "A", "menu", "m", "", "a:child", "/a.html", 1));
        assertTrue(ex.getMessage().contains("下级"));
        verify(mapper, never()).update(anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyInt());
    }

    @DisplayName("上级节点不存在或是按钮节点时拒绝创建")
    @Test
    void invalidParentRejectedOnCreate() {
        PermissionNodeMapper mapper = mock(PermissionNodeMapper.class);
        PermissionCatalog c = catalog(mapper, List.of(node("a:read", "btn", "", "")));

        BizException missing = assertThrows(BizException.class,
                () -> c.create("b:new", "B", "menu", "m", "", "not:exist", "/b.html", 1));
        assertTrue(missing.getMessage().contains("不存在"));

        BizException btn = assertThrows(BizException.class,
                () -> c.create("b:new", "B", "menu", "m", "", "a:read", "/b.html", 1));
        assertTrue(btn.getMessage().contains("按钮"));
    }

    @DisplayName("存在子节点时禁止删除，避免产生孤儿节点")
    @Test
    void deleteWithChildrenRejected() {
        PermissionNodeMapper mapper = mock(PermissionNodeMapper.class);
        when(mapper.exists("custom:root")).thenReturn(true);
        when(mapper.isBuiltin("custom:root")).thenReturn(false);
        when(mapper.countChildren("custom:root")).thenReturn(1);
        PermissionCatalog c = catalog(mapper, List.of());

        BizException ex = assertThrows(BizException.class, () -> c.delete("custom:root"));
        assertTrue(ex.getMessage().contains("子节点"));
        verify(mapper, never()).delete("custom:root");
    }

    @DisplayName("非管理员只拿到自己可见菜单的分组，且不下发角色权限矩阵")
    @Test
    void navGroupsAndRoleMatrixScopedByPermission() {
        PermissionCatalog permCatalog = mock(PermissionCatalog.class);
        when(permCatalog.list()).thenReturn(List.of(
                node("workbench:root", "directory", "", ""),
                node("chat:use", "menu", "workbench:root", "/index.html"),
                node("system:root", "directory", "", "/admin.html"),
                node("console.biz:root", "directory", "system:root", ""),
                node("console.log:root", "directory", "system:root", ""),
                node("usage:read", "menu", "console.biz:root", "/usage.html"),
                node("loginlog:read", "menu", "console.log:root", "/loginlogs.html")));
        RolePermissions rolePermissions = mock(RolePermissions.class);
        when(rolePermissions.permissionsOf(org.mockito.ArgumentMatchers.any())).thenReturn(Set.of("usage:read"));
        when(rolePermissions.roleNames()).thenReturn(Map.of("analyst", "水利分析员"));
        when(rolePermissions.roleMatrix()).thenReturn(List.of(Map.of("role", "analyst", "permissions", List.of("x"))));
        ToolPermissionRegistry toolRegistry = mock(ToolPermissionRegistry.class);
        when(toolRegistry.listForCurrentUser()).thenReturn(List.of());
        PermissionService service = new PermissionService(toolRegistry, rolePermissions, permCatalog);

        UserContext.resumeForAsync(new UserContext.CurrentUser("u", List.of("analyst"), "default", "jwt"));
        try {
            Map<String, Object> result = service.currentPermissions();
            @SuppressWarnings("unchecked")
            List<String> groups = ((List<Map<String, Object>>) result.get("navGroups")).stream()
                    .map(g -> String.valueOf(g.get("code"))).toList();
            assertTrue(groups.contains("console.biz:root"), "可见菜单所在分组应下发");
            assertTrue(groups.contains("system:root"), "分组祖先目录应一并下发");
            assertFalse(groups.contains("console.log:root"), "无可见菜单的分组不应下发");
            assertTrue(((List<?>) result.get("roleMatrix")).isEmpty(), "非管理员不下发角色权限矩阵");
            assertNotNull(result.get("roleNames"), "角色中文名用于显示，所有登录用户都下发");
        } finally {
            UserContext.clear();
        }
    }

    @DisplayName("管理员拿到完整分组与角色矩阵")
    @Test
    void adminGetsFullMatrix() {
        PermissionCatalog permCatalog = mock(PermissionCatalog.class);
        when(permCatalog.list()).thenReturn(List.of(
                node("console.biz:root", "directory", "system:root", ""),
                node("usage:read", "menu", "console.biz:root", "/usage.html")));
        RolePermissions rolePermissions = mock(RolePermissions.class);
        when(rolePermissions.permissionsOf(org.mockito.ArgumentMatchers.any())).thenReturn(Set.of("usage:read"));
        when(rolePermissions.roleNames()).thenReturn(Map.of());
        when(rolePermissions.roleMatrix()).thenReturn(List.of(Map.of("role", "analyst")));
        ToolPermissionRegistry toolRegistry = mock(ToolPermissionRegistry.class);
        when(toolRegistry.listForCurrentUser()).thenReturn(List.of());
        PermissionService service = new PermissionService(toolRegistry, rolePermissions, permCatalog);

        UserContext.resumeForAsync(new UserContext.CurrentUser("admin", List.of("admin"), "default", "jwt"));
        try {
            Map<String, Object> result = service.currentPermissions();
            assertEquals(1, ((List<?>) result.get("roleMatrix")).size());
            assertTrue(Boolean.TRUE.equals(result.get("admin")));
        } finally {
            UserContext.clear();
        }
    }
}
