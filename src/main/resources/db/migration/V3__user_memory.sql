-- 用户个人记忆：问答中让助手记住的要求，按用户+租户隔离，跨会话生效。
-- 最多 20 条由代码控制（超出拒绝写入并提示），避免无限累积撑大每次问答的 system prompt。
CREATE TABLE IF NOT EXISTS user_memory (
    id BIGSERIAL PRIMARY KEY,
    tenant_id VARCHAR(100) NOT NULL DEFAULT 'default',
    user_id VARCHAR(100) NOT NULL,
    content VARCHAR(500) NOT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 同一用户同一条要求只存一次
CREATE UNIQUE INDEX IF NOT EXISTS uk_user_memory ON user_memory(tenant_id, user_id, content);

COMMENT ON TABLE user_memory IS '用户个人记忆：问答中要求助手记住的规则，跨会话生效';
COMMENT ON COLUMN user_memory.tenant_id IS '租户/部门隔离键';
COMMENT ON COLUMN user_memory.user_id IS '用户标识';
COMMENT ON COLUMN user_memory.content IS '要记住的要求原文，最长500字';
