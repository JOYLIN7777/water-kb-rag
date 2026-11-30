package com.joylin.waterkb.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

/** 只读 Text2SQL 安全闸门：危险 SQL 必须被拦，合法查询规范化后放行 */
class SqlGuardTest {

    private SqlGuard guard;

    @BeforeEach
    void setUp() {
        guard = new SqlGuard();
        ReflectionTestUtils.setField(guard, "allowedTablesRaw", "st_hdm_r,st_station_r");
        ReflectionTestUtils.setField(guard, "maxRows", 200);
    }

    @Test
    void allowsSelectOnWhitelistedTable() {
        SqlGuard.Result r = guard.check("SELECT level, flow FROM st_hdm_r WHERE stcd='DWT'");
        assertTrue(r.ok());
        assertTrue(r.sql().endsWith("LIMIT 200"));
    }

    @Test
    void appendsLimitOnlyOnce() {
        SqlGuard.Result r = guard.check("SELECT * FROM st_hdm_r LIMIT 5");
        assertTrue(r.ok());
        assertTrue(r.sql().endsWith("LIMIT 5"));
        assertEquals(1, r.sql().toLowerCase().split("limit").length - 1);
    }

    @Test
    void capsOversizedLimit() {
        SqlGuard.Result r = guard.check("SELECT * FROM st_hdm_r LIMIT 99999");
        assertTrue(r.ok());
        assertTrue(r.sql().endsWith("LIMIT 200"));
    }

    @Test
    void deniesNonSelect() {
        assertFalse(guard.check("UPDATE st_hdm_r SET level=100").ok());
        assertFalse(guard.check("DELETE FROM st_hdm_r").ok());
        assertFalse(guard.check("DROP TABLE st_hdm_r").ok());
    }

    @Test
    void deniesNonWhitelistedTable() {
        SqlGuard.Result r = guard.check("SELECT * FROM sys_user");
        assertFalse(r.ok());
        assertTrue(r.reason().contains("不在可查询范围"));
    }

    @Test
    void deniesMultiStatementAndCommentTrick() {
        assertFalse(guard.check("SELECT 1; DROP TABLE x").ok());
        // 注释里藏 UPDATE 也要被拦（去注释后主句仍是 SELECT，但注释被剥离不应影响判断）
        SqlGuard.Result r = guard.check("SELECT level FROM st_hdm_r /* UPDATE x */");
        assertTrue(r.ok(), "注释被剥离后是合法查询");
        assertFalse(r.sql().contains("UPDATE"));
    }

    @Test
    void deniesUnionAndInto() {
        assertFalse(guard.check("SELECT a FROM st_hdm_r UNION SELECT b FROM sys_user").ok());
        assertFalse(guard.check("SELECT * INTO x FROM st_hdm_r").ok());
    }
}
