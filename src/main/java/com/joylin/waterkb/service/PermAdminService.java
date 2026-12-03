package com.joylin.waterkb.service;

import com.joylin.waterkb.common.VoValues;
import com.joylin.waterkb.dto.admin.PermNodeItemDTO;
import com.joylin.waterkb.dto.admin.PermNodeSaveDTO;
import com.joylin.waterkb.dto.admin.RolePermissionSaveDTO;
import com.joylin.waterkb.security.UnregisteredPermScanner;
import com.joylin.waterkb.vo.PermActionVO;
import com.joylin.waterkb.vo.RoleActionVO;
import com.joylin.waterkb.vo.admin.AdminVO.PermDiscoverVO;
import com.joylin.waterkb.vo.admin.AdminVO.PermNodeVO;
import com.joylin.waterkb.vo.admin.AdminVO.PermSyncVO;
import com.joylin.waterkb.vo.admin.AdminVO.RoleVO;
import com.joylin.waterkb.vo.admin.UnusedPermVO;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 角色与权限节点管理。
 */
@Service
public class PermAdminService {

    private final RolePermissions rolePermissions;
    private final PermissionCatalog permCatalog;
    private final UnregisteredPermScanner unregisteredPermScanner;

    public PermAdminService(RolePermissions rolePermissions, PermissionCatalog permCatalog,
                            UnregisteredPermScanner unregisteredPermScanner) {
        this.rolePermissions = rolePermissions;
        this.permCatalog = permCatalog;
        this.unregisteredPermScanner = unregisteredPermScanner;
    }

    /**
     * 角色权限矩阵。
     */
    public List<RoleVO> roles() {
        List<RoleVO> out = new ArrayList<>();
        for (Map<String, Object> m : rolePermissions.roleMatrix()) {
            out.add(new RoleVO(VoValues.str(m.get("role")), VoValues.str(m.get("name")),
                    VoValues.strListOf(m.get("permissions")), (Boolean) m.get("builtin")));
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
        permCatalog.create(VoValues.str(body.code()), body.name(),
                VoValues.str(body.type()), VoValues.str(body.module()), VoValues.str(body.desc()),
                VoValues.str(body.parentCode()), VoValues.str(body.routePath()),
                VoValues.intOf(body.orderNum()));
        return new PermActionVO("权限节点已创建", VoValues.str(body.code()));
    }

    /**
     * 发现未登记权限节点。
     */
    public PermDiscoverVO discoverPerms(List<PermNodeItemDTO> body) {
        Map<String, Object> result = permCatalog.discover(body);
        return new PermDiscoverVO(VoValues.strListOf(result.get("added")), VoValues.asInt(result.get("updated")));
    }

    /**
     * 对账权限节点清单。
     */
    public PermSyncVO syncPerms(List<PermNodeItemDTO> body) {
        Map<String, Object> result = permCatalog.sync(body);
        return new PermSyncVO(VoValues.strListOf(result.get("added")),
                VoValues.strListOf(result.get("updated")), VoValues.strListOf(result.get("retired")));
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
        permCatalog.update(code, body.name(), VoValues.str(body.type()),
                VoValues.str(body.module()), VoValues.str(body.desc()),
                VoValues.str(body.parentCode()), VoValues.str(body.routePath()),
                VoValues.intOf(body.orderNum()));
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
}
