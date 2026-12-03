package com.joylin.waterkb.service;

import com.joylin.waterkb.mapper.OrgMigrationMapper;
import com.joylin.waterkb.mapper.OrgMigrationRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 组织文档迁移：记录任务并支持失败重放。
 */
@Service
public class OrgMigrationService {

    private static final Logger log = LoggerFactory.getLogger(OrgMigrationService.class);

    /**
     * 错误信息入库上限。
     */
    private static final int MAX_ERROR_LEN = 500;

    private final OrgMigrationMapper mapper;
    private final EsIndexService es;

    public OrgMigrationService(OrgMigrationMapper mapper, EsIndexService es) {
        this.mapper = mapper;
        this.es = es;
    }

    /**
     * 执行一次文档迁移，成功或失败都会落任务记录。
     *
     * @return 迁移的分片数
     */
    public long migrate(String fromTenant, String toTenant) {
        mapper.insert(fromTenant, toTenant);
        try {
            long moved = es.migrateTenant(fromTenant, toTenant);
            mapper.markDone(fromTenant, toTenant, moved);
            log.info("组织文档迁移完成：{} → {}，{} 个分片", fromTenant, toTenant, moved);
            return moved;
        } catch (Exception e) {
            mapper.markFailed(fromTenant, toTenant, abbreviate(e.getMessage()));
            throw new IllegalStateException("组织文档迁移失败：" + e.getMessage(), e);
        }
    }

    /**
     * 重放未完成的任务，返回成功条数。
     */
    public int replayPending() {
        List<OrgMigrationRow> pending = mapper.listPending();
        int done = 0;
        for (OrgMigrationRow task : pending) {
            try {
                long moved = es.migrateTenant(task.getFromTenant(), task.getToTenant());
                mapper.markDone(task.getFromTenant(), task.getToTenant(), moved);
                done++;
                log.info("重放迁移任务成功：{} → {}，{} 个分片",
                        task.getFromTenant(), task.getToTenant(), moved);
            } catch (Exception e) {
                mapper.markFailed(task.getFromTenant(), task.getToTenant(), abbreviate(e.getMessage()));
                log.warn("重放迁移任务失败：{} → {}：{}",
                        task.getFromTenant(), task.getToTenant(), e.getMessage());
            }
        }
        return done;
    }

    /**
     * 最近的任务记录。
     */
    public List<OrgMigrationRow> recent(int limit) {
        return mapper.listRecent(Math.min(Math.max(limit, 1), 200));
    }

    private static String abbreviate(String message) {
        String text = message == null ? "未知错误" : message;
        return text.length() > MAX_ERROR_LEN ? text.substring(0, MAX_ERROR_LEN) : text;
    }
}
