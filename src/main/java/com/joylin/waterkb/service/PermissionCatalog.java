package com.joylin.waterkb.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.joylin.waterkb.common.exception.BizException;
import com.joylin.waterkb.dto.admin.PermNodeItemDTO;
import com.joylin.waterkb.dto.admin.PermNodeSeedDTO;
import com.joylin.waterkb.mapper.PermissionNodeMapper;
import com.joylin.waterkb.mapper.SchemaSeedMapper;
import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.vo.admin.AdminVO.PermNodeVO;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 权限节点目录。
 */
@Service
public class PermissionCatalog {

    private static final Logger log = LoggerFactory.getLogger(PermissionCatalog.class);

    /**
     * 读取内置节点种子。
     */
    private List<PermNodeSeedDTO> builtInNodes() {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("db/seed/perm-nodes.json")) {
            if (in == null) {
                throw new IllegalStateException("db/seed/perm-nodes.json 不存在");
            }
            JsonNode root = new ObjectMapper().readTree(in);
            List<PermNodeSeedDTO> out = new ArrayList<>();
            for (JsonNode n : root.path("nodes")) {
                PermNodeSeedDTO row = new PermNodeSeedDTO();
                row.setCode(n.path("code").asText());
                row.setName(n.path("name").asText());
                row.setType(n.path("type").asText("menu"));
                row.setModule(n.path("module").asText(""));
                row.setDesc(n.path("desc").asText(""));
                row.setParent(n.path("parent").asText(""));
                row.setRoute(n.path("route").asText(""));
                row.setOrder(n.path("order").asInt(0));
                row.setIcon(n.path("icon").asText(""));
                out.add(row);
            }
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("权限节点种子读取失败：" + e.getMessage(), e);
        }
    }

    /**
     * 内置节点改名（旧名 → 新名）：只改仍用旧名的行，用户自定义的名称不覆盖
     */
    private static final Map<String, String[]> RENAMES = Map.of(
            "system:root", new String[]{"系统管理", "管理后台"},
            Permission.ADMIN_ACCESS, new String[]{"管理后台", "进入管理后台"},
            Permission.USER_READ, new String[]{"用户查看", "用户管理"},
            Permission.AUDIT_READ, new String[]{"审计日志", "操作日志"});

    private final PermissionNodeMapper mapper;
    private final SchemaSeedMapper seedMapper;

    public PermissionCatalog() {
        this(null, null);
    }

    @Autowired
    public PermissionCatalog(PermissionNodeMapper mapper, SchemaSeedMapper seedMapper) {
        this.mapper = mapper;
        this.seedMapper = seedMapper;
    }

    /**
     * 结构同步版本号。
     */
    private static final String STRUCTURE_VERSION = "2026-12-02-perm-node-structure-once";

    @PostConstruct
    public void init() {
        List<PermNodeSeedDTO> builtins = builtInNodes();
        // 内置节点缺失时补种（已有节点不动）
        for (PermNodeSeedDTO n : builtins) {
            seedMapper.seedPermissionNode(n);
        }
        // 结构同步（父节点/路由/排序/图标）只做一次版本化迁移：
        // 旧实现每次启动都 UPDATE，管理员在后台改过的层级/路由/排序/图标重启后全被覆盖。
        try {
            if (seedMapper.hasMigration(STRUCTURE_VERSION) == 0) {
                for (PermNodeSeedDTO n : builtins) {
                    seedMapper.syncPermissionNode(n);
                }
                seedMapper.markMigration(STRUCTURE_VERSION);
            }
        } catch (Exception e) {
            log.warn("权限节点结构同步跳过：{}", e.getMessage());
        }
        // 旧名改新名：SQL 层限定只改仍是旧名的记录（幂等，不覆盖管理员改过的显示名）
        RENAMES.forEach((code, pair) -> seedMapper.renamePermissionNode(code, pair[0], pair[1]));
    }

    /**
     * 全部权限节点（内置 + 自定义），按模块与内置顺序排列
     */
    public List<PermNodeVO> list() {
        List<PermNodeVO> out = mapper.listAll();
        for (PermNodeVO node : out) {
            node.setParentCode(node.getParentCode() == null ? "" : node.getParentCode());
            node.setRoutePath(node.getRoutePath() == null ? "" : node.getRoutePath());
            node.setIcon(node.getIcon() == null ? "" : node.getIcon());
        }
        return out;
    }

    /**
     * 权限标识是否存在于目录（角色保存时的合法性校验用）
     */
    public boolean exists(String code) {
        return mapper.exists(code);
    }

    /**
     * 页面自动发现：前端上报本页出现的 data-perm 节点，未知权限码自动建目录项。
     * 只补新增、不改名不删节点——管理员改过的显示名与手动加的节点始终保留。
     */
    public Map<String, Object> discover(List<PermNodeItemDTO> items) {
        List<String> added = new ArrayList<>();
        int updated = 0;
        List<PermNodeItemDTO> safeItems = items == null ? List.of() : items;
        for (PermNodeItemDTO item : safeItems) {
            String code = s(item.code());
            // 目录节点由内置目录维护，不接受页面上报
            if (!code.matches("^[a-z][a-z0-9_.-]*:[a-z][a-z0-9_.-]*$")) {
                continue;
            }
            String type = s(item.type());
            if (!"menu".equals(type) && !"btn".equals(type)) {
                continue;
            }
            String name = s(item.name());
            if (name.length() > 32) {
                name = name.substring(0, 32);
            }
            if (name.isEmpty()) {
                name = code;
            }
            String parent = s(item.parentCode());
            String route = s(item.routePath());
            String module = s(item.module());
            if (module.isEmpty()) {
                module = "自定义";
            }
            try {
                if (exists(code)) {
                    // 内置节点的规范路由由目录定义，页面出现在哪里都不覆盖；
                    // 自定义节点才按页面声明补齐路由
                    mapper.discoverRoute(route, code);
                    updated++;
                } else {
                    mapper.discoverInsert(code, name, type, module, parent, route);
                    added.add(code);
                }
            } catch (DuplicateKeyException e) {
                // 并发上报：另一请求已建好，视为更新即可
                mapper.touch(code);
                updated++;
            }
        }
        return Map.of("added", added, "updated", updated);
    }

    /**
     * 声明式清单对账：以前端 perm-manifest.js 为准同步内置节点。
     * - 清单里的节点：新增或按清单修正 name/层级/路由/排序/类型；
     * - 清单里消失的内置节点：标记"已下线"并从权限树隐藏（不硬删，角色授权不瞬间丢失）；
     * - 用户手工创建的自定义节点：完全不碰。
     */
    public Map<String, Object> sync(List<PermNodeItemDTO> items) {
        List<String> added = new ArrayList<>(), updated = new ArrayList<>(), retired = new ArrayList<>();
        List<PermNodeItemDTO> safe = items == null ? List.of() : items;
        Set<String> codes = new HashSet<>();
        for (PermNodeItemDTO item : safe) {
            String code = s(item.code());
            if (!code.matches("^[a-z][a-z0-9_.-]*:[a-z][a-z0-9_.-]*$")) {
                continue;
            }
            String name = s(item.name());
            if (name.isEmpty()) {
                name = code;
            }
            String type = normalizeType(s(item.type()));
            String parent = s(item.parentCode());
            if (!parent.isEmpty() && !exists(parent)) {
                parent = "";
            }
            String route = s(item.routePath());
            String module = s(item.module());
            int order = item.orderNum() == null ? 0 : item.orderNum();
            codes.add(code);
            try {
                if (exists(code)) {
                    // 只同步内置节点；同名自定义节点保留管理员的手工配置
                    mapper.syncBuiltin(name, type, route, order, module, code);
                    updated.add(code);
                } else {
                    mapper.syncInsert(code, name, type, module.isEmpty() ? "自定义" : module, route, order);
                    added.add(code);
                }
            } catch (DuplicateKeyException e) {
                updated.add(code);
            }
        }
        // 第二阶段：所有节点都建好后统一修正父子关系，避免清单里父节点排在子节点后面导致层级被清空
        for (PermNodeItemDTO item : safe) {
            String code = s(item.code());
            String parent = s(item.parentCode());
            if (code.isEmpty() || parent.isEmpty()) {
                continue;
            }
            if (!codes.contains(parent) && !exists(parent)) {
                continue;
            }
            mapper.setParent(parent, code);
        }
        // 清单中消失的内置节点：标记下线，不删除
        try {
            List<String> builtins = mapper.listActiveBuiltins();
            for (String code : builtins) {
                if (codes.contains(code)) {
                    continue;
                }
                mapper.retire(code);
                retired.add(code);
            }
        } catch (Exception e) {
            log.warn("权限清单下线扫描失败：{}", e.getMessage());
        }
        return Map.of("added", added, "updated", updated, "retired", retired);
    }

    private static String s(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    /**
     * 新增自定义节点：标识格式 xxx:yyy 且不与现有节点冲突（兼容旧 5 参调用）
     */
    public void create(String code, String name, String type, String module, String desc) {
        create(code, name, type, module, desc, "", "", 0);
    }

    /**
     * 若依风格新增：带上级节点、路由路径、显示顺序
     */
    public void create(String code, String name, String type, String module, String desc,
                       String parentCode, String routePath, int orderNum) {
        validateCode(code);
        if (name == null || name.isBlank()) {
            throw BizException.badRequest("权限名称不能为空");
        }
        String trimmedCode = code.trim();
        validateParent(trimmedCode, parentCode);
        String t = normalizeType(type);
        try {
            mapper.create(trimmedCode, name.trim(), t,
                    module == null || module.isBlank() ? "自定义" : module.trim(),
                    desc == null ? "" : desc.trim(),
                    parentCode == null ? "" : parentCode.trim(),
                    routePath == null ? "" : routePath.trim(), orderNum);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw BizException.conflict("权限标识已存在：" + code);
        }
    }

    /**
     * 编辑节点：内置节点只能改显示信息（code 不可变、不可删）；自定义节点全可改（兼容旧 5 参调用）
     */
    public void update(String code, String name, String type, String module, String desc) {
        update(code, name, type, module, desc, "", "", 0);
    }

    /**
     * 若依风格编辑：可改上级节点、路由路径、显示顺序
     */
    public void update(String code, String name, String type, String module, String desc,
                       String parentCode, String routePath, int orderNum) {
        if (!exists(code)) {
            throw BizException.notFound("权限节点不存在：" + code);
        }
        if (name == null || name.isBlank()) {
            throw BizException.badRequest("权限名称不能为空");
        }
        String rawModule = module == null ? "" : module.trim();
        String d = desc == null ? "" : desc.trim();
        if (Boolean.TRUE.equals(mapper.isBuiltin(code))) {
            // 内置节点的层级、类型、路由是接口校验与菜单契约的一部分，后台只允许改显示信息
            mapper.updateBuiltin(code, name.trim(), rawModule, d, orderNum);
            return;
        }
        validateParent(code, parentCode);
        String t = normalizeType(type);
        mapper.update(code, name.trim(), t,
                rawModule.isEmpty() ? "自定义" : rawModule, d,
                parentCode == null ? "" : parentCode.trim(),
                routePath == null ? "" : routePath.trim(), orderNum);
    }

    /**
     * 校验上级节点：必须存在、不能是按钮节点、不能是自己或自己的子孙（防止成环）。
     */
    private void validateParent(String code, String parentCode) {
        String parent = parentCode == null ? "" : parentCode.trim();
        if (parent.isEmpty()) {
            return;
        }
        if (parent.equals(code)) {
            throw BizException.badRequest("上级节点不能是自己");
        }
        Map<String, String> parentOf = new LinkedHashMap<>();
        Map<String, String> typeOf = new LinkedHashMap<>();
        for (PermNodeVO n : list()) {
            parentOf.put(n.getCode(), n.getParentCode() == null ? "" : n.getParentCode());
            typeOf.put(n.getCode(), n.getNodeType() == null ? "" : n.getNodeType());
        }
        if (!parentOf.containsKey(parent)) {
            throw BizException.badRequest("上级节点不存在：" + parent);
        }
        if ("btn".equals(typeOf.get(parent))) {
            throw BizException.badRequest("按钮节点不能作为上级节点");
        }
        String cur = parent;
        int guard = 0;
        while (cur != null && !cur.isEmpty() && guard++ < 64) {
            if (cur.equals(code)) {
                throw BizException.badRequest("上级节点不能选择自己的下级节点");
            }
            cur = parentOf.getOrDefault(cur, "");
        }
    }

    private String normalizeType(String type) {
        return "btn".equals(type) ? "btn" : ("directory".equals(type) ? "directory" : "menu");
    }

    /**
     * 删除节点。
     */
    @Transactional
    public void delete(String code) {
        if (!exists(code)) {
            throw BizException.notFound("权限节点不存在：" + code);
        }
        Boolean builtin = mapper.isBuiltin(code);
        if (Boolean.TRUE.equals(builtin)) {
            throw BizException.forbidden("内置权限节点不可删除（它是接口校验的绑定契约）");
        }
        if (mapper.countChildren(code) > 0) {
            throw BizException.conflict("该节点下还有子节点，请先删除子节点");
        }
        mapper.delete(code);
        mapper.deleteFromRoles(code);
    }

    /**
     * code 只允许小写字母/数字/下划线/连字符，且必须带一个冒号分层（如 report:view）
     */
    private void validateCode(String code) {
        if (code == null || !code.matches("^[a-z][a-z0-9_.-]*:[a-z][a-z0-9_.-]*$")) {
            throw BizException.badRequest("权限标识格式：小写字母开头，形如 report:view（可含点、下划线、短横线）");
        }
    }
}
