package com.joylin.waterkb.service;

import com.joylin.waterkb.common.exception.BizException;
import com.joylin.waterkb.dto.admin.OrgCreateDTO;
import com.joylin.waterkb.dto.admin.OrgUpdateDTO;
import com.joylin.waterkb.dto.admin.PasswordResetDTO;
import com.joylin.waterkb.dto.admin.PermNodeItemDTO;
import com.joylin.waterkb.dto.admin.PermNodeSaveDTO;
import com.joylin.waterkb.dto.admin.RolePermissionSaveDTO;
import com.joylin.waterkb.dto.admin.UserCreateDTO;
import com.joylin.waterkb.dto.admin.UserUpdateDTO;
import com.joylin.waterkb.mapper.ChatSessionStore;
import com.joylin.waterkb.mapper.OrgStore;
import com.joylin.waterkb.mapper.UserStore;
import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.security.Role;
import com.joylin.waterkb.security.UnregisteredPermScanner;
import com.joylin.waterkb.security.UserContext;
import com.joylin.waterkb.vo.OperationResultVO;
import com.joylin.waterkb.vo.OrgActionVO;
import com.joylin.waterkb.vo.PasswordResetActionVO;
import com.joylin.waterkb.vo.PermActionVO;
import com.joylin.waterkb.vo.RoleActionVO;
import com.joylin.waterkb.vo.UserActionVO;
import com.joylin.waterkb.mapper.OrgMigrationRow;
import com.joylin.waterkb.vo.admin.AdminVO.AuditLogVO;
import com.joylin.waterkb.vo.admin.AdminVO.OrgVO;
import com.joylin.waterkb.vo.admin.AdminVO.PasswordResetVO;
import com.joylin.waterkb.vo.admin.AdminVO.PermDiscoverVO;
import com.joylin.waterkb.vo.admin.AdminVO.PermNodeVO;
import com.joylin.waterkb.vo.admin.AdminVO.PermSyncVO;
import com.joylin.waterkb.vo.admin.AdminVO.RoleVO;
import com.joylin.waterkb.vo.admin.AdminVO.UserVO;
import com.joylin.waterkb.vo.admin.UnusedPermVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 管理后台业务服务。
 */
@Service
public class AdminService {

    private static final Logger log = LoggerFactory.getLogger(AdminService.class);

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
    private final OrgMigrationService orgMigrationService;

    /**
     * 组织删除的数据库事务模板。
     */
    @Autowired
    private PlatformTransactionManager txManager;

    public AdminService(UserStore users, RolePermissions rolePermissions,
                        PermissionCatalog permCatalog, AuditService audit,
                        PasswordResetService passwordReset, OrgStore orgs,
                        EsIndexService es, ChatSessionStore chatSessions,
                        LoginCryptoService crypto,
                        UnregisteredPermScanner unregisteredPermScanner,
                        OrgMigrationService orgMigrationService) {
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
        this.orgMigrationService = orgMigrationService;
    }

    /**
     * 组织清单与成员数。
     */
    public List<OrgVO> orgList() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (UserStore.UserAccount u : users.list()) {
            counts.merge(u.tenant() == null ? "default" : u.tenant(), 1, Integer::sum);
        }
        List<OrgVO> out = new ArrayList<>();
        for (OrgVO o : orgs.list()) {
            String key = o.getKey();
            int all = 0;
            for (String k : orgs.subtreeKeys(key)) {
                all += counts.getOrDefault(k, 0);
            }
            o.setMembers(counts.getOrDefault(key, 0));
            o.setMembersAll(all);
            o.setChildren(orgs.childCount(key));
            out.add(o);
        }
        return out;
    }

    /**
     * 组织清单。
     */
    public List<OrgVO> orgOptions() {
        return orgs.list();
    }

    /**
     * 新建组织。
     */
    public OrgActionVO createOrg(OrgCreateDTO body) {
        String key = orgs.create(body.name(), str(body.key()), str(body.parentKey()));
        return new OrgActionVO("组织已创建", key, null, null, null);
    }

    /**
     * 更新组织。
     */
    public OrgActionVO updateOrg(String key, OrgUpdateDTO body) {
        if (!orgs.rename(key, body.name())) {
            throw BizException.notFound("组织不存在：" + key);
        }
        orgs.setParent(key, str(body.parentKey()));
        return new OrgActionVO("组织已更新", key, null, null, null);
    }

    /**
     * 删除组织并迁移数据。
     */
    public OrgActionVO deleteOrg(String key, String moveTo) {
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
        if (moving) {
            if (target.equals(key)) {
                throw BizException.badRequest("不能把数据迁到正在删除的组织");
            }
            if (!orgs.exists(target)) {
                throw BizException.notFound("目标组织不存在：" + target);
            }
        }

        // 数据库部分：账号/会话迁移 + 删组织，同一事务
        int[] counts = new TransactionTemplate(txManager).execute(status -> {
            int movedUserCount = 0;
            int movedSessionCount = 0;
            if (moving) {
                for (UserStore.UserAccount u : members) {
                    if (users.update(u.username(), u.displayName(), u.groups(), target, u.enabled())) {
                        movedUserCount++;
                    }
                }
                movedSessionCount = chatSessions.migrateTenant(key, target);
            }
            long left = users.list().stream().filter(u -> key.equals(u.tenant())).count();
            orgs.delete(key, (int) left);
            return new int[]{movedUserCount, movedSessionCount};
        });
        int movedUsers = counts == null ? 0 : counts[0];
        int movedSessions = counts == null ? 0 : counts[1];

        // ES 不受数据库事务控制：放到事务提交后执行，失败不回滚已提交的数据库改动
        long movedDocs = 0;
        boolean docMigrationFailed = false;
        if (moving) {
            try {
                movedDocs = orgMigrationService.migrate(key, target);
            } catch (Exception e) {
                docMigrationFailed = true;
                log.error("组织 {} 的文档迁移失败，任务已记录待重放：{}", key, e.getMessage());
            }
        }

        StringBuilder msg = new StringBuilder("组织已删除");
        if (movedUsers + movedDocs + movedSessions > 0) {
            msg.append("，迁到 ").append(target).append("：")
                    .append(movedUsers).append(" 个账号、")
                    .append(movedDocs).append(" 个分片、")
                    .append(movedSessions).append(" 个会话");
        }
        if (docMigrationFailed) {
            msg.append("；知识库文档迁移失败，请稍后重试迁移");
        }
        return new OrgActionVO(msg.toString(), key, movedUsers, movedDocs, movedSessions);
    }

    /**
     * 用户列表。
     */
    public List<UserVO> users() {
        List<UserVO> out = new ArrayList<>();
        for (UserStore.UserAccount u : users.list()) {
            out.add(new UserVO(u.username(), u.displayName(), u.groups(), u.tenant(),
                    u.enabled(), u.gender(), u.phone(), u.avatar()));
        }
        return out;
    }

    /**
     * 新增账号。
     */
    @Transactional
    public UserActionVO createUser(UserCreateDTO body) {
        String username = body.username();
        if (!users.create(username, passwordOf(body.password(), body.encrypted()), body.groups(),
                body.tenant(), body.displayName())) {
            throw BizException.conflict("账号已存在，或初始密码不足 8 位");
        }
        if (body.gender() != null || body.phone() != null) {
            users.updateProfile(username, body.gender(), body.phone(), "");
        }
        if (Boolean.FALSE.equals(body.enabled())) {
            users.setEnabled(username, false);
        }
        return new UserActionVO("账号已创建", username.toLowerCase());
    }

    /**
     * 编辑账号。
     */
    @Transactional
    public UserActionVO updateUser(String username, UserUpdateDTO body) {
        String name = username.toLowerCase();
        String me = UserContext.get().userId();
        List<String> groups = body.groups();
        boolean enabled = body.enabled();
        if (name.equals(me) && (!enabled || !groups.contains(Role.ADMIN))) {
            throw BizException.badRequest("不能禁用自己或移除自己的管理员角色");
        }
        UserStore.UserAccount before = users.find(name);
        if (before != null && before.groups().contains(Role.ADMIN)) {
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
        boolean callerAdmin = rolePermissions.permissionsOf(UserContext.get())
                .contains(Permission.ADMIN_ACCESS);
        if (!callerAdmin && groups.contains(Role.ADMIN)) {
            throw BizException.forbidden("只有管理员可以授予管理员角色");
        }
        if (!users.update(name, body.displayName(), groups, body.tenant(), enabled)) {
            throw BizException.notFound("账号不存在：" + name);
        }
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
     * 删除账号。
     */
    public UserActionVO deleteUser(String username) {
        String name = username.toLowerCase();
        if (name.equals(UserContext.get().userId())) {
            throw BizException.badRequest("不能删除当前登录账号");
        }
        if (isLastAdmin(name)) {
            throw BizException.conflict("不能删除最后一个管理员");
        }
        if (!users.delete(name)) {
            throw BizException.notFound("账号不存在：" + name);
        }
        return new UserActionVO("账号已删除", name);
    }

    /**
     * 重置账号密码。
     */
    public UserActionVO resetPassword(String username, PasswordResetDTO body) {
        String name = username.toLowerCase();
        UserStore.UserAccount target = users.find(name);
        if (target != null && target.groups().contains(Role.ADMIN)) {
            throw BizException.forbidden("系统管理员账号的密码不可在用户管理中重置");
        }
        if (!users.resetPassword(name, passwordOf(body.password(), body.encrypted()))) {
            throw BizException.badRequest("账号不存在，或新密码不足 8 位");
        }
        return new UserActionVO("密码已重置", name);
    }

    /**
     * 待处理的密码重置申请。
     */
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
     * 批准密码重置申请。
     */
    public PasswordResetActionVO approvePasswordReset(long id) {
        String code = passwordReset.approve(id, UserContext.get().userId());
        return new PasswordResetActionVO("重置码已生成，请通过可靠渠道告知本人：30 分钟内有效，用一次即作废", code, 30);
    }

    /**
     * 驳回密码重置申请。
     */
    public OperationResultVO rejectPasswordReset(long id) {
        passwordReset.reject(id, UserContext.get().userId());
        return new OperationResultVO("已驳回该申请");
    }

    /**
     * 角色权限矩阵。
     */
    public List<RoleVO> roles() {
        List<RoleVO> out = new ArrayList<>();
        for (Map<String, Object> m : rolePermissions.roleMatrix()) {
            out.add(new RoleVO(str(m.get("role")), str(m.get("name")),
                    strListOf(m.get("permissions")), (Boolean) m.get("builtin")));
        }
        return out;
    }

    /**
     * 保存角色权限。
     */
    public RoleActionVO setRolePermissions(String role, RolePermissionSaveDTO body) {
        rolePermissions.setPermissions(role, body.permissions(), body.roleName());
        return new RoleActionVO("角色已保存并实时生效", rolePermissions.roleName(role), role.toLowerCase());
    }

    /**
     * 删除角色定义。
     */
    public RoleActionVO deleteRole(String role) {
        boolean removed = rolePermissions.deleteRole(role);
        return new RoleActionVO(removed ? "角色定义已删除" : "该角色没有自定义配置", null, role.toLowerCase());
    }

    /**
     * 全部权限节点。
     */
    public List<PermNodeVO> perms() {
        return permCatalog.list();
    }

    /**
     * 新增权限节点。
     */
    public PermActionVO createPerm(PermNodeSaveDTO body) {
        permCatalog.create(str(body.code()), body.name(),
                str(body.type()), str(body.module()), str(body.desc()),
                str(body.parentCode()), str(body.routePath()), intOf(body.orderNum()));
        return new PermActionVO("权限节点已创建", str(body.code()));
    }

    /**
     * 发现未登记权限节点。
     */
    public PermDiscoverVO discoverPerms(List<PermNodeItemDTO> body) {
        Map<String, Object> result = permCatalog.discover(body);
        return new PermDiscoverVO(strListOf(result.get("added")), asInt(result.get("updated")));
    }

    /**
     * 对账权限节点清单。
     */
    public PermSyncVO syncPerms(List<PermNodeItemDTO> body) {
        Map<String, Object> result = permCatalog.sync(body);
        return new PermSyncVO(strListOf(result.get("added")),
                strListOf(result.get("updated")), strListOf(result.get("retired")));
    }

    /**
     * 代码中在用的权限码。
     */
    public Set<String> usedPermCodes() {
        return unregisteredPermScanner.allUsedCodes();
    }

    /**
     * 权限树未登记的权限码。
     */
    public List<UnusedPermVO> unusedPermCodes() {
        return unregisteredPermScanner.scan();
    }

    /**
     * 编辑权限节点。
     */
    public PermActionVO updatePerm(String code, PermNodeSaveDTO body) {
        permCatalog.update(code, body.name(), str(body.type()),
                str(body.module()), str(body.desc()),
                str(body.parentCode()), str(body.routePath()), intOf(body.orderNum()));
        return new PermActionVO("权限节点已更新", code);
    }

    /**
     * 删除权限节点。
     */
    public PermActionVO deletePerm(String code) {
        permCatalog.delete(code);
        rolePermissions.refresh();
        return new PermActionVO("权限节点已删除", code);
    }

    /**
     * 组织迁移任务记录。
     */
    public List<OrgMigrationRow> migrationTasks(int limit) {
        return orgMigrationService.recent(limit);
    }

    /**
     * 重放未完成的组织迁移任务。
     */
    public int replayMigrations() {
        return orgMigrationService.replayPending();
    }

    /**
     * 登录日志。
     */
    public List<AuditLogVO> loginLogs(int limit, String tenant) {
        return audit.loginLogs(tenant, Math.min(Math.max(limit, 1), 10000));
    }

    private String passwordOf(String password, Boolean encrypted) {
        return Boolean.TRUE.equals(encrypted) ? crypto.decrypt(password) : password;
    }

    private boolean isLastAdmin(String candidate) {
        int admins = 0;
        for (UserStore.UserAccount u : users.list()) {
            if (u.enabled() && u.groups().contains(Role.ADMIN) && !u.username().equals(candidate)) {
                admins++;
            }
        }
        return admins == 0;
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    private static String objStr(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static Long asLong(Object v) {
        return v instanceof Number n ? n.longValue() : null;
    }

    private static Integer asInt(Object v) {
        return v instanceof Number n ? n.intValue() : null;
    }

    private static List<String> strListOf(Object v) {
        return v instanceof List<?> list ? list.stream().map(String::valueOf).toList() : List.of();
    }

    private static int intOf(Object v) {
        if (v == null) {
            return 0;
        }
        try {
            return Integer.parseInt(String.valueOf(v).trim());
        } catch (Exception e) {
            return 0;
        }
    }
}
