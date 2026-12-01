-- 会话清单表。
CREATE TABLE IF NOT EXISTS chat_session (
    session_id VARCHAR(80) NOT NULL,
    user_id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64),
    title VARCHAR(200),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, session_id)
);
DROP INDEX IF EXISTS idx_chat_session_owner;
CREATE INDEX IF NOT EXISTS idx_chat_session_owner_v2 ON chat_session(user_id, updated_at DESC);

-- 旧三元组主键迁移：同一账号同一会话多租户重复时保留最新一行，再换成 (user_id, session_id)。
DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM pg_constraint c JOIN pg_class t ON c.conrelid = t.oid
        WHERE t.relname = 'chat_session' AND c.contype = 'p'
          AND pg_get_constraintdef(c.oid) LIKE '%tenant_id%'
    ) THEN
        DELETE FROM chat_session a USING chat_session b
        WHERE a.user_id = b.user_id AND a.session_id = b.session_id
          AND (a.updated_at < b.updated_at
               OR (a.updated_at = b.updated_at AND a.tenant_id < b.tenant_id));
        ALTER TABLE chat_session DROP CONSTRAINT chat_session_pkey;
        ALTER TABLE chat_session ADD PRIMARY KEY (user_id, session_id);
    END IF;
END $$;

-- 用户表。
CREATE TABLE IF NOT EXISTS app_users (
    username VARCHAR(64) PRIMARY KEY,
    password_hash TEXT NOT NULL,
    groups TEXT NOT NULL,
    tenant VARCHAR(64) NOT NULL,
    display_name VARCHAR(128),
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
ALTER TABLE app_users ADD COLUMN IF NOT EXISTS gender VARCHAR(16) DEFAULT '';
ALTER TABLE app_users ADD COLUMN IF NOT EXISTS phone VARCHAR(32) DEFAULT '';
ALTER TABLE app_users ADD COLUMN IF NOT EXISTS avatar TEXT DEFAULT '';
CREATE UNIQUE INDEX IF NOT EXISTS uq_app_users_phone ON app_users(phone) WHERE phone <> '';

-- 组织表。
CREATE TABLE IF NOT EXISTS org_unit (
    org_key VARCHAR(64) PRIMARY KEY,
    name VARCHAR(64) NOT NULL,
    parent_key VARCHAR(64),
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
ALTER TABLE org_unit ADD COLUMN IF NOT EXISTS parent_key VARCHAR(64);

-- 用量表。
CREATE TABLE IF NOT EXISTS model_usage (
    id BIGSERIAL PRIMARY KEY,
    ts TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    user_id VARCHAR(64),
    model VARCHAR(128),
    prompt_tokens BIGINT DEFAULT 0,
    completion_tokens BIGINT DEFAULT 0,
    duration_ms BIGINT DEFAULT 0
);
ALTER TABLE model_usage ADD COLUMN IF NOT EXISTS session_id VARCHAR(128);
ALTER TABLE model_usage ADD COLUMN IF NOT EXISTS question TEXT;
ALTER TABLE model_usage ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(64);
CREATE INDEX IF NOT EXISTS idx_model_usage_ts ON model_usage(ts DESC);
CREATE INDEX IF NOT EXISTS idx_model_usage_tenant_ts ON model_usage(tenant_id, ts DESC);

-- 模型配置表。
CREATE TABLE IF NOT EXISTS model_config (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(200) NOT NULL,
    type VARCHAR(20) NOT NULL CHECK (type IN ('CHAT','EMBEDDING')),
    base_url VARCHAR(500) NOT NULL,
    api_key VARCHAR(1000),
    model_name VARCHAR(200) NOT NULL,
    dimensions INTEGER,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    is_active BOOLEAN NOT NULL DEFAULT FALSE,
    is_default BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
ALTER TABLE model_config ADD COLUMN IF NOT EXISTS is_default BOOLEAN NOT NULL DEFAULT FALSE;
-- 上下文窗口（tokens）：给问答页「上下文圆环」算占用比例用，模型管理里可配
ALTER TABLE model_config ADD COLUMN IF NOT EXISTS context_window INTEGER DEFAULT 128000;
-- 该模型可选上下文窗口档位（JSON数组，如 [128000,256000]）
ALTER TABLE model_config ADD COLUMN IF NOT EXISTS context_windows TEXT DEFAULT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uk_model_active_embedding ON model_config(type) WHERE is_active = TRUE AND type = 'EMBEDDING';

-- 审计表。
CREATE TABLE IF NOT EXISTS audit_log (
    id BIGSERIAL PRIMARY KEY,
    ts TIMESTAMP NOT NULL,
    tenant_id VARCHAR(100) NOT NULL,
    user_id VARCHAR(100) NOT NULL,
    groups TEXT,
    action VARCHAR(200) NOT NULL,
    resource VARCHAR(500),
    detail TEXT,
    ip VARCHAR(100),
    status INT,
    duration_ms BIGINT,
    result VARCHAR(20)
);
CREATE INDEX IF NOT EXISTS idx_audit_tenant_ts ON audit_log(tenant_id, ts DESC);
CREATE INDEX IF NOT EXISTS idx_audit_user ON audit_log(user_id, ts DESC);
CREATE INDEX IF NOT EXISTS idx_audit_login_ts ON audit_log(tenant_id, ts DESC)
    WHERE action LIKE '%/api/auth/login%' OR action LIKE '%/api/auth/refresh%';

-- 密码重置申请表。
CREATE TABLE IF NOT EXISTS password_reset_request (
    id BIGSERIAL PRIMARY KEY,
    username VARCHAR(64) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    code_hash TEXT,
    attempts INT NOT NULL DEFAULT 0,
    request_ip VARCHAR(64),
    requested_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    approved_by VARCHAR(64),
    approved_at TIMESTAMP,
    expires_at TIMESTAMP,
    used_at TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_prr_status ON password_reset_request(status);
CREATE INDEX IF NOT EXISTS idx_prr_user ON password_reset_request(username);

-- 权限节点表。
CREATE TABLE IF NOT EXISTS perm_node (
    code VARCHAR(64) PRIMARY KEY,
    name VARCHAR(64) NOT NULL,
    node_type VARCHAR(16) NOT NULL DEFAULT 'menu',
    module VARCHAR(32) NOT NULL,
    description VARCHAR(256),
    builtin BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
ALTER TABLE perm_node ADD COLUMN IF NOT EXISTS parent_code VARCHAR(64) DEFAULT '';
ALTER TABLE perm_node ADD COLUMN IF NOT EXISTS route_path VARCHAR(128) DEFAULT '';
ALTER TABLE perm_node ADD COLUMN IF NOT EXISTS order_num INT DEFAULT 0;
ALTER TABLE perm_node ADD COLUMN IF NOT EXISTS last_seen_at TIMESTAMP;
ALTER TABLE perm_node ADD COLUMN IF NOT EXISTS retired BOOLEAN DEFAULT FALSE;
ALTER TABLE perm_node ADD COLUMN IF NOT EXISTS icon VARCHAR(32) DEFAULT '';

-- 角色权限表。
CREATE TABLE IF NOT EXISTS role_permissions (
    role VARCHAR(64) NOT NULL,
    permission VARCHAR(64) NOT NULL,
    PRIMARY KEY (role, permission)
);
CREATE TABLE IF NOT EXISTS role_definitions (
    role VARCHAR(64) NOT NULL PRIMARY KEY,
    role_name VARCHAR(128) NOT NULL
);

-- 种子迁移版本表。
CREATE TABLE IF NOT EXISTS seed_migration (
    version VARCHAR(100) PRIMARY KEY,
    applied_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- ============ 水文数据查询：固定SQL工具 + 数据源配置 ============
-- 固定SQL工具：后台可增删改，模型优先调用；SQL模板仍须过 SqlGuard 只读校验
CREATE TABLE IF NOT EXISTS sql_tool (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(100) NOT NULL,
    description VARCHAR(500) NOT NULL DEFAULT '',
    -- 参数定义 JSON：[{"name":"station","desc":"站点名","required":true}]
    params_json TEXT NOT NULL DEFAULT '[]',
    -- SQL 模板，用 ${param} 占位；执行前替换并过 SqlGuard
    sql_template TEXT NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    del_flag CHAR(1) NOT NULL DEFAULT '0',
    create_by VARCHAR(64) NOT NULL DEFAULT '',
    update_by VARCHAR(64) NOT NULL DEFAULT '',
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 数据源配置：单行有效配置（type=mock/jdbc/http），后台可编辑并测试连接
CREATE TABLE IF NOT EXISTS sql_datasource (
    id BIGSERIAL PRIMARY KEY,
    source_type VARCHAR(20) NOT NULL DEFAULT 'mock',
    -- 连接信息 JSON：jdbc 的 url/user/password 或 http 的 url/token（密码不明文回显）
    config_json TEXT NOT NULL DEFAULT '{}',
    -- 模型生成 SQL 时可见的表结构说明
    schema_text TEXT NOT NULL DEFAULT '',
    allowed_tables TEXT NOT NULL DEFAULT '',
    max_rows INTEGER NOT NULL DEFAULT 200,
    del_flag CHAR(1) NOT NULL DEFAULT '0',
    create_by VARCHAR(64) NOT NULL DEFAULT '',
    update_by VARCHAR(64) NOT NULL DEFAULT '',
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
-- 存量库幂等补列
ALTER TABLE sql_tool ADD COLUMN IF NOT EXISTS del_flag CHAR(1) NOT NULL DEFAULT '0';
ALTER TABLE sql_tool ADD COLUMN IF NOT EXISTS create_by VARCHAR(64) NOT NULL DEFAULT '';
ALTER TABLE sql_tool ADD COLUMN IF NOT EXISTS update_by VARCHAR(64) NOT NULL DEFAULT '';
ALTER TABLE sql_datasource ADD COLUMN IF NOT EXISTS del_flag CHAR(1) NOT NULL DEFAULT '0';
ALTER TABLE sql_datasource ADD COLUMN IF NOT EXISTS create_by VARCHAR(64) NOT NULL DEFAULT '';
ALTER TABLE sql_datasource ADD COLUMN IF NOT EXISTS update_by VARCHAR(64) NOT NULL DEFAULT '';
ALTER TABLE sql_datasource ADD COLUMN IF NOT EXISTS created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP;
-- 表与字段注释
COMMENT ON TABLE sql_tool IS '固定SQL查询工具定义';
COMMENT ON COLUMN sql_tool.name IS '工具名称';
COMMENT ON COLUMN sql_tool.params_json IS '参数定义JSON数组';
COMMENT ON COLUMN sql_tool.sql_template IS 'SQL模板，参数以占位';
COMMENT ON COLUMN sql_tool.del_flag IS '逻辑删除标记，0正常1删除';
COMMENT ON TABLE sql_datasource IS '水文数据源配置，仅一行有效';
COMMENT ON COLUMN sql_datasource.source_type IS '数据源类型，mock占位/jdbc直连/http接口';
COMMENT ON COLUMN sql_datasource.config_json IS '连接信息JSON，密码与令牌脱敏回显';
COMMENT ON COLUMN sql_datasource.schema_text IS '表结构说明，供模型生成SQL参考';
COMMENT ON COLUMN sql_datasource.allowed_tables IS '可查询表名白名单，逗号分隔';
COMMENT ON COLUMN sql_datasource.max_rows IS '单次查询最大返回行数';
COMMENT ON COLUMN sql_datasource.del_flag IS '逻辑删除标记，0正常1删除';
-- 保证只有一行配置
CREATE UNIQUE INDEX IF NOT EXISTS uk_sql_datasource_single ON sql_datasource ((true));

-- 系统提示词配置：key=模板路径(如 classpath:prompts/rag-system.st)，value=可编辑模板内容
CREATE TABLE IF NOT EXISTS prompt_config (
    prompt_key VARCHAR(200) PRIMARY KEY,
    content TEXT NOT NULL,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100)
);

-- 多模态问答附件：图片以 base64 存库，不依赖浏览器本地存储
CREATE TABLE IF NOT EXISTS chat_attachment (
    id BIGSERIAL PRIMARY KEY,
    session_id VARCHAR(100) NOT NULL,
    user_id VARCHAR(100) NOT NULL,
    file_name VARCHAR(255),
    mime_type VARCHAR(100),
    content_base64 TEXT NOT NULL,
    question VARCHAR(2000),
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_chat_attachment_session ON chat_attachment(session_id, created_at);
