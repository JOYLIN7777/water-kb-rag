package com.joylin.waterkb.service;

import com.joylin.waterkb.mapper.RolePermissionMapper;
import com.joylin.waterkb.mapper.SchemaSeedMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * 角色种子初始化：用户改过的权限在重启后不能被种子补回来。
 */
class RolePermissionSeedTest {

    @Test
    void 已初始化角色不再写种子权限() {
        RolePermissionMapper mapper = mock(RolePermissionMapper.class);
        SchemaSeedMapper seed = mock(SchemaSeedMapper.class);
        PermissionCatalog catalog = mock(PermissionCatalog.class);
        // 库里 viewer 已有一条权限（用户删过其他种子权限后的状态）
        when(mapper.listAllPermissions()).thenReturn(List.of(Map.of("role", "viewer", "permission", "chat:use")));
        when(mapper.listAllNames()).thenReturn(List.of());

        RolePermissions rp = new RolePermissions(catalog, mapper, seed);
        rp.init();

        // viewer 已有权限记录 → 不得再调用 seedRolePermission（否则删掉的权限会复活）
        verify(seed, never()).seedRolePermission(eq("viewer"), anyString());
        // 角色名称仍可安全写入（ON CONFLICT DO NOTHING）
        verify(seed, atLeastOnce()).seedRoleName(eq("viewer"), anyString());
    }

    @Test
    void 全新角色仍然写全部种子权限() {
        RolePermissionMapper mapper = mock(RolePermissionMapper.class);
        SchemaSeedMapper seed = mock(SchemaSeedMapper.class);
        PermissionCatalog catalog = mock(PermissionCatalog.class);
        when(mapper.listAllPermissions()).thenReturn(List.of());
        when(mapper.listAllNames()).thenReturn(List.of());

        RolePermissions rp = new RolePermissions(catalog, mapper, seed);
        rp.init();

        // viewer 种子有 4 条权限，全新库应全部写入
        verify(seed, times(4)).seedRolePermission(eq("viewer"), anyString());
    }
}
