package com.joylin.waterkb.common;

import com.joylin.waterkb.mapper.RolePermissionMapper;
import com.joylin.waterkb.common.RoleSeeds;
import com.joylin.waterkb.mapper.SchemaSeedMapper;
import com.joylin.waterkb.security.Role;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 角色种子「一次性初始化」：仅全新空库写入 roles.json 的默认角色，之后永不触碰。
 *
 * 与旧实现的区别（企业级要点）：
 * - 旧：每次启动把所有种子权限 INSERT（ON CONFLICT DO NOTHING），用户删掉的权限被复活；
 * - 新：数据库是唯一真相源。种子只在「库里一条角色数据都没有」时写一次并打版本标记，
 *   现有库（含用户改过的权限/名称）升级时只打标记、不写种子，重启绝不覆盖用户数据。
 *
 * roles.json 仅作为首次建库的种子定义，运行期角色权限一律以数据库为准（见 RolePermissions）。
 */
@Component
public class RoleSeedInitializer {

    private static final Logger log = LoggerFactory.getLogger(RoleSeedInitializer.class);

    /**
     * 种子版本标记。
     */
    private static final String VERSION = "2026-12-02-role-seed-once";

    private final RolePermissionMapper roleMapper;
    private final SchemaSeedMapper seedMapper;

    public RoleSeedInitializer(RolePermissionMapper roleMapper, SchemaSeedMapper seedMapper) {
        this.roleMapper = roleMapper;
        this.seedMapper = seedMapper;
    }

    @PostConstruct
    public void init() {
        try {
            if (seedMapper.hasMigration(VERSION) > 0) {
                return;  // 已初始化过：一次性跳过
            }

            boolean hasRoles = !roleMapper.listAllNames().isEmpty()
                    || !roleMapper.listAllPermissions().isEmpty();
            if (hasRoles) {
                // 现有库（含用户改过的角色数据）：只打标记，绝不写种子
                seedMapper.markMigration(VERSION);
                log.info("角色种子跳过：数据库已有角色数据，以库为准");
                return;
            }

            // 全新空库：写一次种子
            Set<String> written = new LinkedHashSet<>();
            for (RoleSeeds.Seed seed : RoleSeeds.load()) {
                String code = seed.code();
                String name = seed.name();
                seedMapper.seedRoleName(code, name);
                Set<String> perms = seed.permissions();
                if (Role.ADMIN.equals(code) || perms.contains("*")) {
                    continue;
                }
                for (String p : perms) {
                    seedMapper.seedRolePermission(code, p);
                }
                written.add(code);
            }
            seedMapper.markMigration(VERSION);
            log.info("角色种子已初始化全新库：{}", written);
        } catch (Exception e) {
            log.warn("角色种子初始化跳过（表不可用）：{}", e.getMessage());
        }
    }


}
