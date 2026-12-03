package com.joylin.waterkb.service;

import com.joylin.waterkb.common.VoValues;
import com.joylin.waterkb.common.exception.BizException;
import com.joylin.waterkb.dto.admin.PasswordResetDTO;
import com.joylin.waterkb.dto.admin.UserCreateDTO;
import com.joylin.waterkb.dto.admin.UserUpdateDTO;
import com.joylin.waterkb.mapper.UserStore;
import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.security.Role;
import com.joylin.waterkb.security.UserContext;
import com.joylin.waterkb.vo.OperationResultVO;
import com.joylin.waterkb.vo.PasswordResetActionVO;
import com.joylin.waterkb.vo.UserActionVO;
import com.joylin.waterkb.vo.admin.AdminVO.AuditLogVO;
import com.joylin.waterkb.vo.admin.AdminVO.PasswordResetVO;
import com.joylin.waterkb.vo.admin.AdminVO.UserVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 账号与密码重置管理。
 */
@Service
public class AdminService {

    private final UserStore users;
    private final RolePermissions rolePermissions;
    private final AuditService audit;
    private final PasswordResetService passwordReset;
    private final LoginCryptoService crypto;

    public AdminService(UserStore users, RolePermissions rolePermissions, AuditService audit,
                        PasswordResetService passwordReset, LoginCryptoService crypto) {
        this.users = users;
        this.rolePermissions = rolePermissions;
        this.audit = audit;
        this.passwordReset = passwordReset;
        this.crypto = crypto;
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
            String name = VoValues.str(row.get("username"));
            UserStore.UserAccount acc = users.find(name);
            String display = acc != null && acc.displayName() != null ? acc.displayName().trim() : "";
            out.add(new PasswordResetVO(
                    VoValues.asLong(row.get("id")), name, display, VoValues.str(row.get("status")),
                    VoValues.asInt(row.get("attempts")), VoValues.objStr(row.get("requestIp")),
                    VoValues.asLong(row.get("requestedAt")), VoValues.objStr(row.get("approvedBy")),
                    VoValues.asLong(row.get("approvedAt")), VoValues.asLong(row.get("expiresAt")),
                    VoValues.asLong(row.get("usedAt"))));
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
}
