package com.joylin.waterkb.service;

import com.joylin.waterkb.common.exception.BizException;
import com.joylin.waterkb.vo.admin.AdminVO.PermNodeVO;
import org.springframework.transaction.annotation.Transactional;
import com.joylin.waterkb.mapper.RoleNameRow;
import com.joylin.waterkb.mapper.RolePermissionMapper;
import com.joylin.waterkb.mapper.RolePermissionRow;
import com.joylin.waterkb.common.RoleSeeds;

import jakarta.annotation.PostConstruct;
import org.springframework.context.annotation.DependsOn;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.security.Role;
import com.joylin.waterkb.security.UserContext;

/**
 * 角色 → 权限码映射（企业级 RBAC 的唯一判定处）。
 */
@Service
@DependsOn("roleSeedInitializer")
public class RolePermissions {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(RolePermissions.class);

    /**
     * 可为 null：单测与无数据库环境只用内置默认
     */
    private final RolePermissionMapper mapper;
    /**
     * 权限节点目录：自定义权限码的合法性校验来源
     */
    private final PermissionCatalog catalog;

    /**
     * 运行期角色权限表（以库为准），volatile 保证并发读到最新快照
     */
    private volatile Map<String, Set<String>> effective = Map.of();

    /**
     * 角色中文显示名（role_definitions 表），与权限矩阵一起下发给后台页面
     */
    private volatile Map<String, String> roleNames = Map.of();

    /**
     * 无数据库环境（单测）：用 roles.json 种子初始化内存视图，不写库
     */
    public RolePermissions() {
        this.catalog = null; this.mapper = null;
        Map<String, Set<String>> fromSeed = new LinkedHashMap<>();
        Map<String, String> names = new LinkedHashMap<>();
        // 单测环境无数据库，用种子定义建内存视图（不写库）
        for (RoleSeeds.Seed seed : RoleSeeds.load()) {
            names.put(seed.code(), seed.name());
            if (!seed.permissions().contains("*")) {
                fromSeed.put(seed.code(), seed.permissions());
            }
        }
        this.effective = Map.copyOf(fromSeed);
        this.roleNames = Map.copyOf(names);
    }

    /**
     * 兼容单测：不接 Mapper。
     */
    public RolePermissions(PermissionCatalog catalog) {
        this(catalog, null);
    }

    @Autowired
    public RolePermissions(PermissionCatalog catalog, RolePermissionMapper mapper) {
        this.catalog = catalog;
        this.mapper = mapper;
    }

    @PostConstruct
    public void init() {
        // 数据库是唯一真相源：只从库加载，不在运行期写种子。
        // 首次建库的角色种子由 RoleSeedInitializer 用版本标记做一次性初始化，
        // 之后用户改的权限/名称重启绝不被覆盖。
        refresh();
    }

    /**
     * 从数据库整体重载角色权限到内存视图。
     */
    public void refresh() {
        if (mapper == null) {
            effective = Map.of();
            roleNames = Map.of();
            return;
        }
        Map<String, Set<String>> fromDb = new LinkedHashMap<>();
        for (RolePermissionRow row : mapper.listAllPermissions()) {
            fromDb.computeIfAbsent(row.getRole().trim(), k -> new LinkedHashSet<>())
                    .add(row.getPermission().trim());
        }
        effective = Map.copyOf(fromDb);
        Map<String, String> names = new LinkedHashMap<>();
        for (RoleNameRow row : mapper.listAllNames()) {
            names.put(row.getRole().trim(), row.getRoleName().trim());
        }
        roleNames = Map.copyOf(names);
    }

    /**
     * admin 拥有的全部权限码：以权限目录（数据库）为准，新增节点自动拥有。
     */
    private Set<String> adminPermissions() {
        if (catalog == null) {
            return Set.copyOf(Permission.ALL);  // 仅单测无数据库环境
        }
        try {
            Set<String> fromDb = new LinkedHashSet<>();
            for (PermNodeVO node : catalog.list()) {
                String code = node.getCode();
                if (code != null && !code.isEmpty() && !"null".equals(code)) {
                    fromDb.add(code);
                }
            }
            return Set.copyOf(fromDb);
        } catch (Exception e) {
            log.warn("权限目录读取失败，admin权限码为空：{}", e.getMessage());
            return Set.of();
        }
    }

    /**
     * 获取某用户拥有的全部权限码（只读视图）
     */
    public Set<String> permissionsOf(UserContext.CurrentUser user) {
        if (user == null || user.isAnonymous()) {
            return Set.of();
        }
        if (user.hasGroup(Role.ADMIN)) {
            return adminPermissions();
        }
        Set<String> result = new LinkedHashSet<>();
        for (Map.Entry<String, Set<String>> e : effective.entrySet()) {
            if (user.hasGroup(e.getKey())) {
                result.addAll(e.getValue());
            }
        }
        return Set.copyOf(result);
    }

    /**
     * 是否拥有其中任意一个权限；all=true 时要求全部拥有
     */
    public boolean allows(UserContext.CurrentUser user, String[] needed, boolean all) {
        if (needed == null || needed.length == 0) {
            return true;
        }
        if (user == null || user.isAnonymous()) {
            return false;
        }
        if (user.hasGroup(Role.ADMIN)) {
            return true;   // 超级角色直接放行
        }
        Set<String> owned = permissionsOf(user);
        if (all) {
            return List.of(needed).stream().allMatch(owned::contains);
        }
        return List.of(needed).stream().anyMatch(owned::contains);
    }

    /**
     * 供前端展示：系统中所有角色及其权限（带中文显示名）
     */
    public List<Map<String, Object>> roleMatrix() {
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> all = new LinkedHashSet<>(effective.keySet());
        all.addAll(roleNames.keySet());   // 只建了名称还没配权限的角色也要能看到
        // Map.copyOf 的 keySet 顺序不保证稳定，直接遍历会让角色列表每次刷新都不一样。
        // 固定按角色码排序，admin 作为超级角色放最后，便于对照。
        List<String> roles = new ArrayList<>(all);
        roles.sort((a, b) -> {
            boolean aa = Role.ADMIN.equals(a), ba = Role.ADMIN.equals(b);
            if (aa != ba) {
                return aa ? 1 : -1;
            }
            return a.compareToIgnoreCase(b);
        });
        roles.forEach(role -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("role", role);
            m.put("name", roleNames.getOrDefault(role, role));
            m.put("permissions", role.equals(Role.ADMIN)
                    ? List.copyOf(adminPermissions()) : List.copyOf(effective.getOrDefault(role, Set.of())));
            m.put("builtin", Role.ADMIN.equals(role));   // 只有 admin 不可删，其余都是库里可配的
            out.add(m);
        });
        return out;
    }

    /**
     * 角色码 → 中文显示名（只读视图）。所有登录用户可拿它做展示，不暴露角色权限明细。
     */
    public Map<String, String> roleNames() {
        return roleNames;
    }

    /**
     * 角色中文显示名：DB 自定义名称优先，内置回落，未知角色原样返回
     */
    public String roleName(String role) {
        String key = normalize(role);
        return roleNames.getOrDefault(key, key);
    }

    /**
     * 设置角色权限（后台编辑保存）。admin 恒为全权限不可改；权限码必须全部合法。
     * 写库成功后重建内存视图，下一次接口调用立即生效，无需重启。
     */
    public void setPermissions(String role, List<String> permissions) {
        setPermissions(role, permissions, null);
    }

    /**
     * displayName 非空时同时落角色名称，供后台列表/用户管理下拉统一显示。
     * 事务保证「删旧权限+插新权限+改名」原子性；内存视图在提交后重建，
     * 避免中途失败把残缺权限载入内存、下一次请求就按错误权限鉴权。
     */
    @Transactional
    public void setPermissions(String role, List<String> permissions, String displayName) {
        String name = normalize(role);
        if (name.isEmpty()) {
            throw BizException.badRequest("角色名不能为空");
        }
        if (name.equals(Role.ADMIN)) {
            throw BizException.forbidden("管理员角色拥有全部权限，不可修改");
        }
        if (!name.matches("^[a-z][a-z0-9_-]{1,31}$")) {
            throw BizException.badRequest("角色标识需以英文小写字母开头，2-32 位，只能含小写字母、数字、下划线、短横线");
        }
        if (permissions == null || permissions.stream().anyMatch(p ->
                catalog == null ? !Permission.ALL.contains(p) : !catalog.exists(p))) {
            throw BizException.badRequest("存在不合法的权限码");
        }
        if (mapper == null) {
            throw new IllegalStateException("当前环境无数据库，角色权限不可配置");
        }
        mapper.deletePermissions(name);
        for (String p : new LinkedHashSet<>(permissions)) {
            mapper.insertPermission(name, p);
        }
        String label = displayName == null ? "" : displayName.trim();
        if (!label.isEmpty()) {
            mapper.upsertName(name, label);
        }
        // 事务提交后再重建内存视图：事务回滚时不能让残缺状态进内存。
        // 两参数重载自调用时没有事务上下文，直接 refresh 保持兼容。
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            refresh();
                        }
                    });
        } else {
            refresh();
        }
    }

    /**
     * 删除角色定义：admin 不可删；DB 中没有记录的角色无需删除（内置默认不可移除）
     */
    @Transactional
    public boolean deleteRole(String role) {
        String name = normalize(role);
        if (name.equals(Role.ADMIN)) {
            throw BizException.forbidden("管理员角色不可删除");
        }
        if (mapper == null) {
            throw new IllegalStateException("当前环境无数据库，角色权限不可配置");
        }
        int rows = mapper.deletePermissions(name);
        mapper.deleteName(name);
        refresh();
        return rows > 0;
    }

    private static String normalize(String role) {
        return role == null ? "" : role.trim().toLowerCase();
    }
}
