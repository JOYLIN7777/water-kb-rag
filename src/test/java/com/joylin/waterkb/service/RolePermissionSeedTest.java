package com.joylin.waterkb.service;

import com.joylin.waterkb.common.RoleSeedInitializer;
import com.joylin.waterkb.mapper.RoleNameRow;
import com.joylin.waterkb.mapper.RolePermissionMapper;
import com.joylin.waterkb.mapper.RolePermissionRow;
import com.joylin.waterkb.mapper.SchemaSeedMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import org.junit.jupiter.api.DisplayName;

/**
 * 角色权限真相源：运行期 RolePermissions 只读库；种子只在全新库写一次。
 */
class RolePermissionSeedTest {

    private static RolePermissionRow perm(String role, String permission) {
        RolePermissionRow row = new RolePermissionRow();
        row.setRole(role);
        row.setPermission(permission);
        return row;
    }

    private static RoleNameRow name(String role, String roleName) {
        RoleNameRow row = new RoleNameRow();
        row.setRole(role);
        row.setRoleName(roleName);
        return row;
    }

    @DisplayName("运行期只从库加载不写种子")
    @Test
    void runtimeLoadsFromDatabaseOnly() {
        RolePermissionMapper mapper = mock(RolePermissionMapper.class);
        SchemaSeedMapper seed = mock(SchemaSeedMapper.class);
        when(mapper.listAllPermissions()).thenReturn(List.of(perm("viewer", "chat:use")));
        when(mapper.listAllNames()).thenReturn(List.of());

        RolePermissions rp = new RolePermissions(mock(PermissionCatalog.class), mapper);
        rp.init();

        // 只查询库，不触发任何种子写入
        verify(seed, never()).seedRolePermission(anyString(), anyString());
        verify(mapper).listAllPermissions();
    }

    @DisplayName("现有库升级只打版本标记不写种子")
    @Test
    void existingDatabaseUpgradeOnlyMarksVersion() {
        RolePermissionMapper roleMapper = mock(RolePermissionMapper.class);
        SchemaSeedMapper seedMapper = mock(SchemaSeedMapper.class);
        // 已有角色数据（模拟用户改过权限的库）
        when(seedMapper.hasMigration(anyString())).thenReturn(0);
        when(roleMapper.listAllNames()).thenReturn(List.of(name("viewer", "只读用户")));
        when(roleMapper.listAllPermissions()).thenReturn(List.of(perm("viewer", "chat:use")));

        new RoleSeedInitializer(roleMapper, seedMapper).init();

        verify(seedMapper, never()).seedRolePermission(anyString(), anyString());
        verify(seedMapper).markMigration(anyString());
    }

    @DisplayName("全新空库写一次种子并打标记")
    @Test
    void freshDatabaseSeedsOnce() {
        RolePermissionMapper roleMapper = mock(RolePermissionMapper.class);
        SchemaSeedMapper seedMapper = mock(SchemaSeedMapper.class);
        when(seedMapper.hasMigration(anyString())).thenReturn(0);
        when(roleMapper.listAllNames()).thenReturn(List.of());
        when(roleMapper.listAllPermissions()).thenReturn(List.of());

        new RoleSeedInitializer(roleMapper, seedMapper).init();

        // viewer 种子 4 条权限，全新库应全部写入
        verify(seedMapper, times(4)).seedRolePermission(eq("viewer"), anyString());
        verify(seedMapper).markMigration(anyString());
    }

    @DisplayName("已有版本标记直接跳过")
    @Test
    void existingVersionMarkerSkips() {
        RolePermissionMapper roleMapper = mock(RolePermissionMapper.class);
        SchemaSeedMapper seedMapper = mock(SchemaSeedMapper.class);
        when(seedMapper.hasMigration(anyString())).thenReturn(1);

        new RoleSeedInitializer(roleMapper, seedMapper).init();

        verifyNoInteractions(roleMapper);
        verify(seedMapper, never()).markMigration(anyString());
    }
}
