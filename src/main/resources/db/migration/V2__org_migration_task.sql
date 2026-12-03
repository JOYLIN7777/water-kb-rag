-- 组织迁移任务表：记录「删除组织时把知识库文档迁到目标组织」的跨存储任务。
-- 数据库改动走事务，ES 迁移不属于同一事务，失败后由本表记录并可重放。
CREATE TABLE IF NOT EXISTS org_migration_task (
    id          BIGSERIAL PRIMARY KEY,
    from_tenant VARCHAR(64) NOT NULL,
    to_tenant   VARCHAR(64) NOT NULL,
    status      VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    attempts    INT         NOT NULL DEFAULT 0,
    moved_docs  BIGINT      NOT NULL DEFAULT 0,
    last_error  VARCHAR(500),
    created_at  TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_org_migration_status ON org_migration_task (status);
CREATE UNIQUE INDEX IF NOT EXISTS uq_org_migration_pair
    ON org_migration_task (from_tenant, to_tenant)
    WHERE status <> 'DONE';
