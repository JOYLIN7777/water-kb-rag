package com.joylin.waterkb.controller;

import com.joylin.waterkb.common.exception.BizException;
import com.joylin.waterkb.dto.admin.OrgCreateDTO;
import com.joylin.waterkb.dto.admin.OrgUpdateDTO;
import com.joylin.waterkb.dto.admin.PasswordResetDTO;
import com.joylin.waterkb.dto.admin.PermNodeSaveDTO;
import com.joylin.waterkb.dto.admin.RolePermissionSaveDTO;
import com.joylin.waterkb.dto.admin.UserCreateDTO;
import com.joylin.waterkb.dto.admin.UserUpdateDTO;
import com.joylin.waterkb.mapper.ChatSessionStore;
import com.joylin.waterkb.mapper.OrgStore;
import com.joylin.waterkb.security.UnregisteredPermScanner;
import com.joylin.waterkb.service.AuditService;
import com.joylin.waterkb.service.EsIndexService;
import com.joylin.waterkb.service.LoginCryptoService;
import com.joylin.waterkb.service.PasswordResetService;
import com.joylin.waterkb.service.PermissionCatalog;
import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.security.RequirePermission;
import com.joylin.waterkb.vo.OperationResultVO;
import com.joylin.waterkb.vo.OrgActionVO;
import com.joylin.waterkb.vo.PasswordResetActionVO;
import com.joylin.waterkb.vo.PermActionVO;
import com.joylin.waterkb.vo.RoleActionVO;
import com.joylin.waterkb.vo.UserActionVO;
import com.joylin.waterkb.vo.admin.AdminVO.AuditLogVO;
import com.joylin.waterkb.vo.admin.AdminVO.OrgVO;
import com.joylin.waterkb.vo.admin.AdminVO.PasswordResetVO;
import com.joylin.waterkb.vo.admin.AdminVO.PermDiscoverVO;
import com.joylin.waterkb.vo.admin.AdminVO.PermNodeVO;
import com.joylin.waterkb.vo.admin.AdminVO.PermSyncVO;
import com.joylin.waterkb.vo.admin.AdminVO.RoleVO;
import com.joylin.waterkb.vo.admin.AdminVO.UserVO;
import jakarta.validation.Valid;
import com.joylin.waterkb.service.RolePermissions;
import com.joylin.waterkb.security.UserContext;
import com.joylin.waterkb.mapper.UserStore;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.joylin.waterkb.mapper.ChatSessionStore;
import com.joylin.waterkb.mapper.OrgStore;
import com.joylin.waterkb.security.UnregisteredPermScanner;
import com.joylin.waterkb.service.EsIndexService;
import com.joylin.waterkb.service.LoginCryptoService;

/**
 * 管理后台接口：用户查询与维护、角色权限、登录日志。
 */
@RestController
@RequestMapping("/api/admin")
@RequirePermission(Permission.ADMIN_ACCESS)
public class AdminController {

    private final UserStore users;
    private final RolePermissions rolePermissions;
    private final PermissionCatalog permCatalog;
    private final AuditService audit;
    private final PasswordResetService passwordReset;
    private final OrgStore orgs;
    private final EsIndexService es;
    private final ChatSessionStore chatSessions;
    private final LoginCryptoService crypto;
    private final UnregisteredPermScanner unregisteredPermScanner;

    public AdminController(UserStore users, RolePermissions rolePermissions,
                           PermissionCatalog permCatalog, AuditService audit,
                           PasswordResetService passwordReset,
                           OrgStore orgs,
                           EsIndexService es,
                           ChatSessionStore chatSessions,
                           LoginCryptoService crypto,
                           UnregisteredPermScanner unregisteredPermScanner) {
        this.users = users;
        this.rolePermissions = rolePermissions;
        this.permCatalog = permCatalog;
        this.audit = audit;
        this.passwordReset = passwordReset;
        this.orgs = orgs;
        this.es = es;
        this.chatSessions = chatSessions;
        this.crypto = crypto;
        this.unregisteredPermScanner = unregisteredPermScanner;
    }

    // ---------- 组织（界面上叫"组织"，底层仍是账号的 tenant 字段） ----------

    /**
     * 组织清单 + 成员数：组织架构页的主数据。
     */
    @GetMapping("/orgs")
    public List<OrgVO> orgList() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (UserStore.UserAccount u : users.list()) {
            counts.merge(u.tenant() == null ? "default" : u.tenant(), 1, Integer::sum);
        }
        List<OrgVO> out = new ArrayList<>();
        for (Map<String, Object> m : orgs.list()) {
            String key = String.valueOf(m.get("key"));
            int all = 0;
            for (String k : orgs.subtreeKeys(key)) all += counts.getOrDefault(k, 0);
            out.add(new OrgVO(key, String.valueOf(m.get("name")),
                    String.valueOf(m.getOrDefault("parentKey", "")),
                    (Boolean) m.get("builtin"), counts.getOrDefault(key, 0), all, orgs.childCount(key)));
        }
        return out;
    }

    /**

     * 新建组织：标识留空则自动生成；parentKey 决定挂在哪个节点下（空=顶层）

     */
    @PostMapping("/orgs")
    public OrgActionVO createOrg(@Valid @RequestBody OrgCreateDTO body) {
        String key = orgs.create(body.name(), str(body.key()), str(body.parentKey()));
        return new OrgActionVO("组织已创建", key, null, null, null);
    }

    /**
     * 更新组织：改名与调整上级都可选。
     */
    @PutMapping("/orgs/{key}")
    public OrgActionVO updateOrg(@PathVariable String key, @Valid @RequestBody OrgUpdateDTO body) {
        if (!orgs.rename(key, body.name())) throw BizException.notFound("组织不存在：" + key);
        orgs.setParent(key, str(body.parentKey()));
        return new OrgActionVO("组织已更新", key, null, null, null);
    }

    /**
     * 删除组织。
     */
    /**
     * 删除组织，返回连带迁移的统计。
     */
    @DeleteMapping("/orgs/{key}")
    public OrgActionVO deleteOrg(@PathVariable String key,
                                 @RequestParam(required = false) String moveTo) {
        List<UserStore.UserAccount> members = users.list().stream()
                .filter(u -> key.equals(u.tenant())).toList();
        long docs = es.countByTenant(key);
        int sessions = chatSessions.countByTenant(key);
        String target = moveTo == null ? "" : moveTo.trim();
        boolean moving = !target.isEmpty();

        if (!moving && (!members.isEmpty() || docs > 0 || sessions > 0)) {
            throw BizException.conflict("该组织下还有 " + members.size() + " 个账号、"
                    + docs + " 个知识库分片、" + sessions + " 个会话。请选择迁移目标，连数据一起搬走后再删");
        }

        int movedUsers = 0;
        long movedDocs = 0;
        int movedSessions = 0;
        if (moving) {
            if (target.equals(key)) throw BizException.badRequest("不能把数据迁到正在删除的组织");
            if (!orgs.exists(target)) throw BizException.notFound("目标组织不存在：" + target);
            for (UserStore.UserAccount u : members) {
                if (users.update(u.username(), u.displayName(), u.groups(), target, u.enabled())) movedUsers++;
            }
            movedDocs = es.migrateTenant(key, target);
            movedSessions = chatSessions.migrateTenant(key, target);
        }

        long left = users.list().stream().filter(u -> key.equals(u.tenant())).count();
        orgs.delete(key, (int) left);

        StringBuilder msg = new StringBuilder("组织已删除");
        if (movedUsers + movedDocs + movedSessions > 0) {
            msg.append("，迁到 ").append(target).append("：")
                    .append(movedUsers).append(" 个账号、")
                    .append(movedDocs).append(" 个分片、")
                    .append(movedSessions).append(" 个会话");
        }
        return new OrgActionVO(msg.toString(), key, movedUsers, movedDocs, movedSessions);
    }

    /**

     * 用户列表：只返回可展示字段，绝不带出密码哈希

     */
    @GetMapping("/users")
    public List<UserVO> users() {
        List<UserVO> out = new ArrayList<>();
        for (UserStore.UserAccount u : users.list()) {
            out.add(new UserVO(u.username(), u.displayName(), u.groups(), u.tenant(),
                    u.enabled(), u.gender(), u.phone(), u.avatar()));
        }
        return out;
    }

    /**

     * 新增账号

     */
    /**
     * 管理端设置密码：encrypted 为 true 时先解密。
     */
    private String passwordOf(String password, Boolean encrypted) {
        return Boolean.TRUE.equals(encrypted) ? crypto.decrypt(password) : password;
    }

    @PostMapping("/users")
    public UserActionVO createUser(@Valid @RequestBody UserCreateDTO body) {
        String username = body.username();
        if (!users.create(username, passwordOf(body.password(), body.encrypted()), body.groups(),
                body.tenant(), body.displayName())) {
            throw BizException.conflict("账号已存在，或初始密码不足 8 位");
        }
        // 资料字段与启用状态
        if (body.gender() != null || body.phone() != null) {
            users.updateProfile(username, body.gender(), body.phone(), "");
        }
        if (Boolean.FALSE.equals(body.enabled())) users.setEnabled(username, false);
        return new UserActionVO("账号已创建", username.toLowerCase());
    }

    /**

     * 编辑账号：显示名、角色组、空间、启用状态

     */
    @PutMapping("/users/{username}")
    public UserActionVO updateUser(@PathVariable String username, @Valid @RequestBody UserUpdateDTO body) {
        String name = username.toLowerCase();
        String me = UserContext.get().userId();
        List<String> groups = body.groups();
        boolean enabled = body.enabled();
        if (name.equals(me) && (!enabled || !groups.contains("admin"))) {
            throw BizException.badRequest("不能禁用自己或移除自己的管理员角色");
        }
        UserStore.UserAccount before = users.find(name);
        // 系统管理员账号：角色/组织/状态是系统底座不可动，但资料字段（显示名、性别、手机号、头像）允许编辑。
        if (before != null && before.groups().contains("admin")) {
            boolean sameGroups = groups.equals(before.groups());
            String wantedTenant = body.tenant().trim();
            boolean sameTenant = wantedTenant.isEmpty() || wantedTenant.equals(before.tenant());
            if (!sameGroups || !sameTenant || enabled != before.enabled()) {
                throw BizException.forbidden("系统管理员的角色、所属组织和启用状态不可修改");
            }
            users.updateProfile(name,
                    body.gender() != null ? body.gender() : before.gender(),
                    body.phone() != null ? body.phone() : before.phone(),
                    body.avatar() != null ? body.avatar() : before.avatar());
            return new UserActionVO("账号已更新", name);
        }
        // 非 admin 调用者不得自行提权进 admin 组
        boolean callerAdmin = rolePermissions.permissionsOf(UserContext.get()).contains(Permission.ADMIN_ACCESS);
        if (!callerAdmin && groups.contains("admin")) {
            throw BizException.forbidden("只有管理员可以授予管理员角色");
        }
        if (!users.update(name, body.displayName(), groups, body.tenant(), enabled)) {
            throw BizException.notFound("账号不存在：" + name);
        }
        // 资料字段缺省时保留原值，避免编辑一项就把另外两项清空
        UserStore.UserAccount after = users.find(name);
        if (after != null) {
            users.updateProfile(name,
                    body.gender() != null ? body.gender() : after.gender(),
                    body.phone() != null ? body.phone() : after.phone(),
                    body.avatar() != null ? body.avatar() : after.avatar());
        }
        return new UserActionVO("账号已更新", name);
    }

    /**

     * 删除账号：保护自己与最后一个管理员

     */
    @DeleteMapping("/users/{username}")
    public UserActionVO deleteUser(@PathVariable String username) {
        String name = username.toLowerCase();
        if (name.equals(UserContext.get().userId())) {
            throw BizException.badRequest("不能删除当前登录账号");
        }
        if (isLastAdmin(name)) throw BizException.conflict("不能删除最后一个管理员");
        if (!users.delete(name)) throw BizException.notFound("账号不存在：" + name);
        return new UserActionVO("账号已删除", name);
    }

    /**

     * 重置密码：不要求原密码，仅管理员可操作

     */
    @PostMapping("/users/{username}/reset-password")
    public UserActionVO resetPassword(@PathVariable String username, @Valid @RequestBody PasswordResetDTO body) {
        String name = username.toLowerCase();
        UserStore.UserAccount target = users.find(name);
        if (target != null && target.groups().contains("admin")) {
            throw BizException.forbidden("系统管理员账号的密码不可在用户管理中重置");
        }
        if (!users.resetPassword(name, passwordOf(body.password(), body.encrypted()))) {
            throw BizException.badRequest("账号不存在，或新密码不足 8 位");
        }
        return new UserActionVO("密码已重置", name);
    }

    // ---------- 密码重置申请（忘记密码流程的管理侧） ----------

    /**
     * 待处理的密码重置申请：待审批 + 已发码未使用（后者便于回答"码给了怎么没用"）。
     */
    @GetMapping("/password-resets")
    public List<PasswordResetVO> passwordResets() {
        List<PasswordResetVO> out = new ArrayList<>();
        for (Map<String, Object> row : passwordReset.list()) {
            String name = str(row.get("username"));
            UserStore.UserAccount acc = users.find(name);
            String display = acc != null && acc.displayName() != null ? acc.displayName().trim() : "";
            out.add(new PasswordResetVO(
                    asLong(row.get("id")), name, display, str(row.get("status")),
                    asInt(row.get("attempts")), objStr(row.get("requestIp")),
                    asLong(row.get("requestedAt")), objStr(row.get("approvedBy")),
                    asLong(row.get("approvedAt")), asLong(row.get("expiresAt")), asLong(row.get("usedAt"))));
        }
        return out;
    }

    /**

     * 批准申请：生成一次性重置码并返回明文（仅此一次），由管理员通过可靠渠道告知本人

     */
    @PostMapping("/password-resets/{id}/approve")
    public PasswordResetActionVO approvePasswordReset(@PathVariable long id) {
        String code = passwordReset.approve(id, UserContext.get().userId());
        return new PasswordResetActionVO("重置码已生成，请通过可靠渠道告知本人：30 分钟内有效，用一次即作废", code, 30);
    }

    /**

     * 驳回申请

     */
    @PostMapping("/password-resets/{id}/reject")
    public OperationResultVO rejectPasswordReset(@PathVariable long id) {
        passwordReset.reject(id, UserContext.get().userId());
        return new OperationResultVO("已驳回该申请");
    }

    private boolean isLastAdmin(String candidate) {
        int admins = 0;
        for (UserStore.UserAccount u : users.list()) {
            if (u.enabled() && u.groups().contains("admin") && !u.username().equals(candidate)) admins++;
        }
        return admins == 0;
    }

    private static String str(Object v) { return v == null ? "" : String.valueOf(v).trim(); }

    private static String objStr(Object v) { return v == null ? null : String.valueOf(v); }

    private static Long asLong(Object v) { return v instanceof Number n ? n.longValue() : null; }

    private static Integer asInt(Object v) { return v instanceof Number n ? n.intValue() : null; }

    private static List<String> strListOf(Object v) {
        return v instanceof List<?> list ? list.stream().map(String::valueOf).toList() : List.of();
    }
    private static int intOf(Object v) {
        if (v == null) return 0;
        try { return Integer.parseInt(String.valueOf(v).trim()); } catch (Exception e) { return 0; }
    }

    /**

     * 角色 → 权限码矩阵

     */
    @GetMapping("/roles")
    public List<RoleVO> roles() {
        List<RoleVO> out = new ArrayList<>();
        for (Map<String, Object> m : rolePermissions.roleMatrix()) {
            out.add(new RoleVO(str(m.get("role")), str(m.get("name")),
                    strListOf(m.get("permissions")), (Boolean) m.get("builtin")));
        }
        return out;
    }

    /**

     * 编辑角色权限：保存后立即生效（内存缓存重建），admin 恒为全权限不可改

     */
    @PutMapping("/roles/{role}/permissions")
    public RoleActionVO setRolePermissions(@PathVariable String role,
                                           @Valid @RequestBody RolePermissionSaveDTO body) {
        rolePermissions.setPermissions(role, body.permissions(), body.roleName());
        return new RoleActionVO("角色已保存并实时生效", rolePermissions.roleName(role), role.toLowerCase());
    }

    /**

     * 删除角色定义：删除后该角色回落内置默认（无记录的角色按无权限处理）

     */
    @DeleteMapping("/roles/{role}")
    public RoleActionVO deleteRole(@PathVariable String role) {
        boolean removed = rolePermissions.deleteRole(role);
        return new RoleActionVO(removed ? "角色定义已删除" : "该角色没有自定义配置", null, role.toLowerCase());
    }

    // ==================== 权限节点目录（菜单权限页） ====================

    /**

     * 全部权限节点（内置 + 自定义）

     */
    @GetMapping("/perms")
    public List<PermNodeVO> perms() {
        List<PermNodeVO> out = new ArrayList<>();
        for (Map<String, Object> m : permCatalog.list()) {
            out.add(new PermNodeVO(
                    str(m.get("code")), str(m.get("name")), str(m.get("nodeType")),
                    str(m.get("module")), objStr(m.get("description")), (Boolean) m.get("builtin"),
                    str(m.get("parentCode")), str(m.get("routePath")),
                    asInt(m.get("orderNum")), str(m.get("icon"))));
        }
        return out;
    }

    /**

     * 新增自定义权限节点

     */
    @PostMapping("/perms")
    public PermActionVO createPerm(@Valid @RequestBody PermNodeSaveDTO body) {
        permCatalog.create(str(body.code()), body.name(),
                str(body.type()), str(body.module()), str(body.desc()),
                str(body.parentCode()), str(body.routePath()), intOf(body.orderNum()));
        return new PermActionVO("权限节点已创建", str(body.code()));
    }

    /**

     * 页面自动发现：把本页声明的 data-perm 节点补进权限树，返回新增项

     */
    @PostMapping("/perms/discover")
    public PermDiscoverVO discoverPerms(@RequestBody List<Map<String, Object>> body) {
        Map<String, Object> result = permCatalog.discover(body);
        return new PermDiscoverVO(strListOf(result.get("added")), asInt(result.get("updated")));
    }

    /**

     * 声明式清单对账：新增/改名/改路由/改层级，清单里消失的内置节点标记下线

     */
    @PostMapping("/perms/sync")
    public PermSyncVO syncPerms(@RequestBody List<Map<String, Object>> body) {
        Map<String, Object> result = permCatalog.sync(body);
        return new PermSyncVO(strListOf(result.get("added")),
                strListOf(result.get("updated")), strListOf(result.get("retired")));
    }

    /**

     * 代码里所有在用的权限码（含已注册），供新增弹窗校验手填码是否真能生效

     */
    @GetMapping("/perms/used-codes")
    public java.util.Set<String> usedPermCodes() {
        return unregisteredPermScanner.allUsedCodes();
    }

    /**

     * 代码里在用、但权限树还没建的权限码（供新增权限弹窗快捷选择，选了就能控制真实功能）

     */
    @GetMapping("/perms/unused-codes")
    public List<Map<String, Object>> unusedPermCodes() {
        return unregisteredPermScanner.scan();
    }

    /**

     * 编辑节点显示信息；内置节点不可改标识、不可删除

     */
    @PutMapping("/perms/{code}")
    public PermActionVO updatePerm(@PathVariable String code, @Valid @RequestBody PermNodeSaveDTO body) {
        permCatalog.update(code, body.name(), str(body.type()),
                str(body.module()), str(body.desc()),
                str(body.parentCode()), str(body.routePath()), intOf(body.orderNum()));
        return new PermActionVO("权限节点已更新", code);
    }

    /**

     * 删除节点：仅自定义节点可删，同时清理各角色的该权限配置

     */
    @DeleteMapping("/perms/{code}")
    public PermActionVO deletePerm(@PathVariable String code) {
        permCatalog.delete(code);
        // 数据库里的角色配置已同步清理，重载内存角色矩阵让变更立即生效
        rolePermissions.refresh();
        return new PermActionVO("权限节点已删除", code);
    }

    /**

     * 登录日志：从审计里按登录相关动作过滤（含成功与失败）。审计员凭 loginlog:read 可读

     */
    @GetMapping("/login-logs")
    @RequirePermission(Permission.LOGINLOG_READ)
    public List<AuditLogVO> loginLogs(@RequestParam(required = false, defaultValue = "100") int limit) {
        String tenant = UserContext.get().tenantId();
        List<AuditLogVO> out = new ArrayList<>();
        for (Map<String, Object> m : audit.loginLogs(tenant, Math.min(Math.max(limit, 1), 10000))) {
            out.add(new AuditLogVO(m.get("ts"), objStr(m.get("tenant_id")), objStr(m.get("user_id")),
                    objStr(m.get("groups")), objStr(m.get("action")), objStr(m.get("resource")),
                    objStr(m.get("detail")), objStr(m.get("ip")),
                    asInt(m.get("status")), asLong(m.get("duration_ms")), objStr(m.get("result"))));
        }
        return out;
    }
}
