package com.joylin.waterkb.common;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 角色种子定义读取处。
 */
public final class RoleSeeds {

    /**
     * 角色种子定义。
     */
    public record Seed(String code, String name, Set<String> permissions) {
    }

    private RoleSeeds() {
    }

    /**
     * 读取角色种子。
     */
    public static List<Seed> load() {
        try (InputStream in = RoleSeeds.class.getClassLoader().getResourceAsStream("db/seed/roles.json")) {
            if (in == null) {
                throw new IllegalStateException("db/seed/roles.json 不存在");
            }
            JsonNode root = new ObjectMapper().readTree(in);
            List<Seed> out = new ArrayList<>();
            for (JsonNode n : root.path("roles")) {
                Set<String> perms = new LinkedHashSet<>();
                for (JsonNode p : n.path("permissions")) {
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
