package com.joylin.waterkb.service;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 固定 SQL 工具的参数填充：正确替换 + 注入防护 + 缺参检测 */
class FixedSqlToolServiceTest {

    @Test
    void fillsParams() {
        String tpl = "SELECT level FROM st_hdm_r WHERE stcd = ${station} AND ts > ${since} LIMIT 1";
        String sql = FixedSqlToolService.fillTemplate(tpl,
                Map.of("station", "DWT", "since", "2026-01-01"));
        assertEquals("SELECT level FROM st_hdm_r WHERE stcd = DWT AND ts > 2026-01-01 LIMIT 1", sql);
    }

    @Test
    void escapesSingleQuoteToPreventInjection() {
        String tpl = "SELECT * FROM st_hdm_r WHERE name = ${name}";
        String sql = FixedSqlToolService.fillTemplate(tpl,
                Map.of("name", "DWT' OR 1=1 --"));
        assertTrue(sql.contains("DWT'' OR 1=1 --"));
        assertFalse(sql.contains("= DWT' OR"));
    }

    @Test
    void missingParamReturnsNull() {
        String tpl = "SELECT * FROM st_hdm_r WHERE stcd = ${station}";
        assertNull(FixedSqlToolService.fillTemplate(tpl, Map.of()));
    }
}
