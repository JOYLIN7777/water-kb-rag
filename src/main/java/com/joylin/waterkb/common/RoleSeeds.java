package com.joylin.waterkb.common;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * roles.json 角色种子定义的统一读取处（唯一真相源）。
 * 仅用于：①全新库首次初始化写种子；②无数据库单测建内存视图。
 * 运行期角色权限一律以数据库为准，不再读本文件。
 */
public final class RoleSeeds {

    /** 角色种子定义：code / 中文名 / 权限码集合 */
    public record Seed(String code, String name, Set<String> permissions) {
    }

    private RoleSeeds() {
    }

    /** 从 classpath 的 roles.json 读取全部角色种子 */
    public static List<Seed> load() {
        try (InputStream in = RoleSeeds.class.getClassLoader().getResourceAsStream("roles.json")) {
            if (in == null) {
                throw new IllegalStateException("roles.json 不存在");
            }
            com.fasterxml.jackson.databind.JsonNode root =
                    new com.fasterxml.jackson.databind.ObjectMapper().readTree(in);
            List<Seed> out = new ArrayList<>();
            for (com.fasterxml.jackson.databind.JsonNode n : root.path("roles")) {
                Set<String> perms = new LinkedHashSet<>();
                for (com.fasterxml.jackson.databind.JsonNode p : n.path("permissions")) {
                    perms.add(p.asText());
                }
                out.add(new Seed(n.path("code").asText(), n.path("name").asText(), perms));
            }
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("角色种子读取失败：" + e.getMessage(), e);
        }
    }
}
