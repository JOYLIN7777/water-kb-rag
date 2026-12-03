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
import com.joylin.waterkb.service.AdminService;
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

/**
 * 管理后台接口。
 */
@RestController
@RequestMapping("/api/admin")
@RequirePermission(Permission.ADMIN_ACCESS)
public class AdminController {

    private final AdminService admin;

    public AdminController(AdminService admin) {
        this.admin = admin;
    }

    @GetMapping("/orgs")
    public List<OrgVO> orgList() {
        return admin.orgList();
    }

    @PostMapping("/orgs")
    public OrgActionVO createOrg(@Valid @RequestBody OrgCreateDTO body) {
        return admin.createOrg(body);
    }

    @PutMapping("/orgs/{key}")
    public OrgActionVO updateOrg(@PathVariable String key, @Valid @RequestBody OrgUpdateDTO body) {
        return admin.updateOrg(key, body);
    }

    @DeleteMapping("/orgs/{key}")
    public OrgActionVO deleteOrg(@PathVariable String key,
                                 @RequestParam(required = false) String moveTo) {
        return admin.deleteOrg(key, moveTo);
    }

    @GetMapping("/users")
    public List<UserVO> users() {
        return admin.users();
    }

    @PostMapping("/users")
    public UserActionVO createUser(@Valid @RequestBody UserCreateDTO body) {
        return admin.createUser(body);
    }

    @PutMapping("/users/{username}")
    public UserActionVO updateUser(@PathVariable String username,
                                   @Valid @RequestBody UserUpdateDTO body) {
        return admin.updateUser(username, body);
    }

    @DeleteMapping("/users/{username}")
    public UserActionVO deleteUser(@PathVariable String username) {
        return admin.deleteUser(username);
    }

    @PostMapping("/users/{username}/reset-password")
    public UserActionVO resetPassword(@PathVariable String username,
                                      @Valid @RequestBody PasswordResetDTO body) {
        return admin.resetPassword(username, body);
    }

    @GetMapping("/password-resets")
    public List<PasswordResetVO> passwordResets() {
        return admin.passwordResets();
    }

    @PostMapping("/password-resets/{id}/approve")
    public PasswordResetActionVO approvePasswordReset(@PathVariable long id) {
        return admin.approvePasswordReset(id);
    }

    @PostMapping("/password-resets/{id}/reject")
    public OperationResultVO rejectPasswordReset(@PathVariable long id) {
        return admin.rejectPasswordReset(id);
    }

    @GetMapping("/roles")
    public List<RoleVO> roles() {
        return admin.roles();
    }

    @PutMapping("/roles/{role}/permissions")
    public RoleActionVO setRolePermissions(@PathVariable String role,
                                           @Valid @RequestBody RolePermissionSaveDTO body) {
        return admin.setRolePermissions(role, body);
    }

    @DeleteMapping("/roles/{role}")
    public RoleActionVO deleteRole(@PathVariable String role) {
        return admin.deleteRole(role);
    }

    @GetMapping("/perms")
    public List<PermNodeVO> perms() {
        return admin.perms();
    }

    @PostMapping("/perms")
    public PermActionVO createPerm(@Valid @RequestBody PermNodeSaveDTO body) {
        return admin.createPerm(body);
    }

    @PostMapping("/perms/discover")
    public PermDiscoverVO discoverPerms(@RequestBody List<PermNodeItemDTO> body) {
        return admin.discoverPerms(body);
    }

    @PostMapping("/perms/sync")
    public PermSyncVO syncPerms(@RequestBody List<PermNodeItemDTO> body) {
        return admin.syncPerms(body);
    }

    @GetMapping("/perms/used-codes")
    public Set<String> usedPermCodes() {
        return admin.usedPermCodes();
    }

    @GetMapping("/perms/unused-codes")
    public List<UnusedPermVO> unusedPermCodes() {
        return admin.unusedPermCodes();
    }

    @PutMapping("/perms/{code}")
    public PermActionVO updatePerm(@PathVariable String code,
                                   @Valid @RequestBody PermNodeSaveDTO body) {
        return admin.updatePerm(code, body);
    }

    @DeleteMapping("/perms/{code}")
    public PermActionVO deletePerm(@PathVariable String code) {
        return admin.deletePerm(code);
    }

    @GetMapping("/login-logs")
    @RequirePermission(Permission.LOGINLOG_READ)
    public List<AuditLogVO> loginLogs(@RequestParam(required = false, defaultValue = "100") int limit) {
        return admin.loginLogs(limit, UserContext.get().tenantId());
    }
}
