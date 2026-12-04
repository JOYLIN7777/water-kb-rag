package com.joylin.waterkb.service;

import com.joylin.waterkb.dto.admin.PermNodeSaveDTO;
import com.joylin.waterkb.security.UnregisteredPermScanner;
import com.joylin.waterkb.vo.admin.AdminVO.RoleVO;
import com.joylin.waterkb.vo.admin.UnusedPermVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 角色权限管理服务测试。
 */
class PermAdminServiceTest {

    private RolePermissions rolePermissions;
    private PermissionCatalog permCatalog;
    private UnregisteredPermScanner scanner;
    private PermAdminService service;

    @BeforeEach
    void setUp() {
        rolePermissions = mock(RolePermissions.class);
        permCatalog = mock(PermissionCatalog.class);
        scanner = mock(UnregisteredPermScanner.class);
        service = new PermAdminService(rolePermissions, permCatalog, scanner);
    }

    @DisplayName("角色矩阵转换为出参列表")
    @Test
    void rolesMapFromMatrix() {
        when(rolePermissions.roleMatrix()).thenReturn(List.of(Map.of(
                "role", "analyst",
                "name", "分析员",
                "permissions", List.of("chat:use", "doc:read"),
                "builtin", true)));

        List<RoleVO> out = service.roles();
        assertEquals(1, out.size());
        assertEquals("analyst", out.get(0).role());
        assertEquals("分析员", out.get(0).name());
        assertEquals(2, out.get(0).permissions().size());
        assertTrue(out.get(0).builtin());
    }

    @DisplayName("新增权限节点按 DTO 字段透传")
    @Test
    void createPermPassesFields() {
        PermNodeSaveDTO body = new PermNodeSaveDTO("doc:export", "导出文档", "btn",
                "doc", "导出用", "doc:root", "/doc", 3);

        service.createPerm(body);

        ArgumentCaptor<Integer> orderCaptor = ArgumentCaptor.forClass(Integer.class);
        verify(permCatalog).create(
                org.mockito.ArgumentMatchers.eq("doc:export"),
                org.mockito.ArgumentMatchers.eq("导出文档"),
                org.mockito.ArgumentMatchers.eq("btn"),
                org.mockito.ArgumentMatchers.eq("doc"),
                org.mockito.ArgumentMatchers.eq("导出用"),
                org.mockito.ArgumentMatchers.eq("doc:root"),
                org.mockito.ArgumentMatchers.eq("/doc"),
                orderCaptor.capture());
        assertEquals(3, orderCaptor.getValue());
    }

    @DisplayName("删除权限节点后刷新角色权限视图")
    @Test
    void deletePermRefreshesRoleView() {
        service.deletePerm("doc:export");

        verify(permCatalog).delete("doc:export");
        verify(rolePermissions).refresh();
    }

    @DisplayName("未登记权限码委托扫描器")
    @Test
    void unusedCodesDelegateToScanner() {
        UnusedPermVO vo = new UnusedPermVO("doc:export", "导出文档", List.of("a.tsx:1"));
        when(scanner.scan()).thenReturn(List.of(vo));

        List<UnusedPermVO> out = service.unusedPermCodes();
        assertEquals(1, out.size());
        assertEquals("doc:export", out.get(0).code());
    }

    @DisplayName("在用权限码委托扫描器")
    @Test
    void usedCodesDelegateToScanner() {
        when(scanner.allUsedCodes()).thenReturn(Set.of("chat:use"));

        assertEquals(Set.of("chat:use"), service.usedPermCodes());
    }

    @DisplayName("权限发现结果转换为出参")
    @Test
    void discoverPermsMapsResult() {
        when(permCatalog.discover(org.mockito.ArgumentMatchers.anyList()))
                .thenReturn(Map.of("added", List.of("doc:export"), "updated", 2));

        var out = service.discoverPerms(List.of());
        assertEquals(1, out.added().size());
        assertEquals(2, out.updated());
    }
}
