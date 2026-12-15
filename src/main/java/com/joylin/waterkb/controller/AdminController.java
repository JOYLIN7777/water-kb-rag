package com.joylin.waterkb.controller;

import com.joylin.waterkb.dto.admin.OrgCreateDTO;
import com.joylin.waterkb.dto.admin.OrgUpdateDTO;
import com.joylin.waterkb.dto.admin.PasswordResetDTO;
import com.joylin.waterkb.dto.admin.PermNodeItemDTO;
import com.joylin.waterkb.dto.admin.PermNodeSaveDTO;
import com.joylin.waterkb.dto.admin.RolePermissionSaveDTO;
import com.joylin.waterkb.dto.admin.UserCreateDTO;
import com.joylin.waterkb.dto.admin.UserUpdateDTO;
import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.security.RequirePermission;
import com.joylin.waterkb.security.UserContext;
import com.joylin.waterkb.mapper.OrgMigrationRow;
import com.joylin.waterkb.service.AdminService;
import com.joylin.waterkb.service.OrgAdminService;
import com.joylin.waterkb.service.PermAdminService;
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
import com.joylin.waterkb.vo.admin.UnusedPermVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Set;
import io.swagger.v3.oas.annotations.Operation;

/**
 * 管理后台接口。
 */
@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final AdminService admin;
    private final OrgAdminService orgAdmin;
    private final PermAdminService permAdmin;

    public AdminController(AdminService admin, OrgAdminService orgAdmin, PermAdminService permAdmin) {
        this.admin = admin;
        this.orgAdmin = orgAdmin;
        this.permAdmin = permAdmin;
    }

    /**
     * 组织清单。
     */
    @Operation(summary = "组织清单。")
    @GetMapping("/orgs")
    @RequirePermission(Permission.ORG_READ)
    public List<OrgVO> orgList() {
        return orgAdmin.orgList();
    }

    /**
     * 新建组织。
     */
    @Operation(summary = "新建组织。")
    @PostMapping("/orgs")
    @RequirePermission(Permission.ORG_WRITE)
    public OrgActionVO createOrg(@Valid @RequestBody OrgCreateDTO body) {
        return orgAdmin.createOrg(body);
    }

    /**
     * 更新组织。
     */
    @Operation(summary = "更新组织。")
    @PutMapping("/orgs/{key}")
    @RequirePermission(Permission.ORG_WRITE)
    public OrgActionVO updateOrg(@PathVariable String key, @Valid @RequestBody OrgUpdateDTO body) {
        return orgAdmin.updateOrg(key, body);
    }

    /**
     * 删除组织。
     */
    @Operation(summary = "删除组织。")
    @DeleteMapping("/orgs/{key}")
    @RequirePermission(Permission.ORG_WRITE)
    public OrgActionVO deleteOrg(@PathVariable String key,
                                 @RequestParam(required = false) String moveTo) {
        return orgAdmin.deleteOrg(key, moveTo);
    }

    /**
     * 组织迁移任务记录。
     */
    @Operation(summary = "组织迁移任务记录。")
    @GetMapping("/orgs/migrations")
    @RequirePermission(Permission.ORG_READ)
    public List<OrgMigrationRow> migrationTasks(
            @RequestParam(required = false, defaultValue = "50") int limit) {
        return orgAdmin.migrationTasks(limit);
    }

    /**
     * 重放未完成的组织迁移任务。
     */
    @Operation(summary = "重放组织迁移任务。")
    @PostMapping("/orgs/migrations/replay")
    @RequirePermission(Permission.ORG_WRITE)
    public OperationResultVO replayMigrations() {
        return new OperationResultVO("已重放 " + orgAdmin.replayMigrations() + " 条迁移任务");
    }

    /**
     * 用户列表。
     */
    @Operation(summary = "用户列表。")
    @GetMapping("/users")
    @RequirePermission(Permission.USER_READ)
    public List<UserVO> users() {
        return admin.users();
    }

    /**
     * 新增账号。
     */
    @Operation(summary = "新增账号。")
    @PostMapping("/users")
    @RequirePermission(Permission.USER_WRITE)
    public UserActionVO createUser(@Valid @RequestBody UserCreateDTO body) {
        return admin.createUser(body);
    }

    /**
     * 编辑账号。
     */
    @Operation(summary = "编辑账号。")
    @PutMapping("/users/{username}")
    @RequirePermission(Permission.USER_WRITE)
    public UserActionVO updateUser(@PathVariable String username,
                                   @Valid @RequestBody UserUpdateDTO body) {
        return admin.updateUser(username, body);
    }

    /**
     * 删除账号。
     */
    @Operation(summary = "删除账号。")
    @DeleteMapping("/users/{username}")
    @RequirePermission(Permission.USER_WRITE)
    public UserActionVO deleteUser(@PathVariable String username) {
        return admin.deleteUser(username);
    }

    /**
     * 重置账号密码。
     */
    @Operation(summary = "重置账号密码。")
    @PostMapping("/users/{username}/reset-password")
    @RequirePermission(Permission.USER_RESETPWD)
    public UserActionVO resetPassword(@PathVariable String username,
                                      @Valid @RequestBody PasswordResetDTO body) {
        return admin.resetPassword(username, body);
    }

    /**
     * 密码重置申请列表。
     */
    @Operation(summary = "密码重置申请列表。")
    @GetMapping("/password-resets")
    @RequirePermission(Permission.USER_READ)
    public List<PasswordResetVO> passwordResets() {
        return admin.passwordResets();
    }

    /**
     * 批准密码重置申请。
     */
    @Operation(summary = "批准密码重置申请。")
    @PostMapping("/password-resets/{id}/approve")
    @RequirePermission(Permission.USER_RESETPWD)
    public PasswordResetActionVO approvePasswordReset(@PathVariable long id) {
        return admin.approvePasswordReset(id);
    }

    /**
     * 驳回密码重置申请。
     */
    @Operation(summary = "驳回密码重置申请。")
    @PostMapping("/password-resets/{id}/reject")
    @RequirePermission(Permission.USER_RESETPWD)
    public OperationResultVO rejectPasswordReset(@PathVariable long id) {
        return admin.rejectPasswordReset(id);
    }

    /**
     * 角色权限矩阵。
     */
    @Operation(summary = "角色权限矩阵。")
    @GetMapping("/roles")
    @RequirePermission(Permission.ROLE_READ)
    public List<RoleVO> roles() {
        return permAdmin.roles();
    }

    /**
     * 保存角色权限。
     */
    @Operation(summary = "保存角色权限。")
    @PutMapping("/roles/{role}/permissions")
    @RequirePermission(Permission.ROLE_WRITE)
    public RoleActionVO setRolePermissions(@PathVariable String role,
                                           @Valid @RequestBody RolePermissionSaveDTO body) {
        return permAdmin.setRolePermissions(role, body);
    }

    /**
     * 删除角色定义。
     */
    @Operation(summary = "删除角色定义。")
    @DeleteMapping("/roles/{role}")
    @RequirePermission(Permission.ROLE_WRITE)
    public RoleActionVO deleteRole(@PathVariable String role) {
        return permAdmin.deleteRole(role);
    }

    /**
     * 权限节点清单。
     */
    @Operation(summary = "权限节点清单。")
    @GetMapping("/perms")
    @RequirePermission(Permission.PERM_READ)
    public List<PermNodeVO> perms() {
        return permAdmin.perms();
    }

    /**
     * 新增权限节点。
     */
    @Operation(summary = "新增权限节点。")
    @PostMapping("/perms")
    @RequirePermission(Permission.PERM_WRITE)
    public PermActionVO createPerm(@Valid @RequestBody PermNodeSaveDTO body) {
        return permAdmin.createPerm(body);
    }

    /**
     * 发现并登记页面权限节点。
     */
    @Operation(summary = "发现并登记页面权限节点。")
    @PostMapping("/perms/discover")
    @RequirePermission(Permission.PERM_WRITE)
    public PermDiscoverVO discoverPerms(@RequestBody List<PermNodeItemDTO> body) {
        return permAdmin.discoverPerms(body);
    }

    /**
     * 对账权限节点清单。
     */
    @Operation(summary = "对账权限节点清单。")
    @PostMapping("/perms/sync")
    @RequirePermission(Permission.PERM_WRITE)
    public PermSyncVO syncPerms(@RequestBody List<PermNodeItemDTO> body) {
        return permAdmin.syncPerms(body);
    }

    /**
     * 代码中在用的权限码。
     */
    @Operation(summary = "代码中在用的权限码。")
    @GetMapping("/perms/used-codes")
    @RequirePermission(Permission.PERM_READ)
    public Set<String> usedPermCodes() {
        return permAdmin.usedPermCodes();
    }

    /**
     * 未登记的权限码。
     */
    @Operation(summary = "未登记的权限码。")
    @GetMapping("/perms/unused-codes")
    @RequirePermission(Permission.PERM_READ)
    public List<UnusedPermVO> unusedPermCodes() {
        return permAdmin.unusedPermCodes();
    }

    /**
     * 更新权限节点。
     */
    @Operation(summary = "更新权限节点。")
    @PutMapping("/perms/{code}")
    @RequirePermission(Permission.PERM_WRITE)
    public PermActionVO updatePerm(@PathVariable String code,
                                   @Valid @RequestBody PermNodeSaveDTO body) {
        return permAdmin.updatePerm(code, body);
    }

    /**
     * 删除权限节点。
     */
    @Operation(summary = "删除权限节点。")
    @DeleteMapping("/perms/{code}")
    @RequirePermission(Permission.PERM_WRITE)
    public PermActionVO deletePerm(@PathVariable String code) {
        return permAdmin.deletePerm(code);
    }

    /**
     * 登录日志。
     */
    @Operation(summary = "登录日志。")
    @GetMapping("/login-logs")
    @RequirePermission(Permission.LOGINLOG_READ)
    public List<AuditLogVO> loginLogs(@RequestParam(required = false, defaultValue = "100") int limit) {
        return admin.loginLogs(limit, UserContext.get().tenantId());
    }
}
