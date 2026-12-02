package com.joylin.waterkb.vo;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 通用操作结果响应，替代散落各处的 Map.of("message", ..., "key", ...)。
 * 只序列化非 null 字段，保证 JSON 结构与原 Map 完全一致，前端无需改动。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MessageVO(
        /** 面向用户的操作结果提示（如"创建成功""上下文窗口已更新"） */
        String message,
        /** 组织/部门的唯一标识 key（组织相关操作返回） */
        String key,
        /** 主键标识（模型、配置项等数字主键） */
        Long id,
        /** 用户名（用户相关操作返回） */
        String username,
        /** 名称（模型/角色等返回） */
        String name,
        /** 权限码或令牌码（权限、重置码等返回） */
        String code,
        /** 资源类型（模型启停等操作返回，如 CHAT / EMBEDDING） */
        String type,
        /** 是否成功（会话相关操作返回 ok 字段） */
        Boolean ok,
        /** 会话标识（会话相关操作返回） */
        String sessionId,
        /** 是否成功删除（删除会话接口返回） */
        Boolean removed,
        /** 是否已清理（清理历史接口返回） */
        Boolean cleared,
        /** 删除的分片数量（删除文档操作返回） */
        Integer deletedChunks,
        /** 文件名（文档操作返回） */
        String fileName,
        /** 组织删除后迁移的用户数 */
        Integer movedUsers,
        /** 组织删除后迁移的文档数 */
        Integer movedDocs,
        /** 组织删除后迁移的会话数 */
        Integer movedSessions,
        /** 令牌有效期（分钟，密码重置等返回） */
        Integer ttlMinutes,
        /** 上下文窗口大小（tokens，模型配置操作返回） */
        Integer contextWindow,
        /** 连通性测试结果说明（模型测试接口返回） */
        String result,
        /** 角色标识（角色管理操作返回） */
        String role,
        /** 是否已删除（SQL工具删除接口返回） */
        Boolean deleted,
        /** 服务是否健康（搜索健康检查接口返回） */
        Boolean healthy) {

    /** 只带提示信息的简单结果 */
    public static MessageVO of(String message) {
        return new MessageVO(message, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    /** 带提示与数字主键的结果 */
    public static MessageVO of(String message, long id) {
        return new MessageVO(message, null, id, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }
}
