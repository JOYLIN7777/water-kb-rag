package com.joylin.waterkb.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 用户个人记忆的持久化入口：按租户+用户隔离，支持增删查与计数。
 */
@Mapper
public interface UserMemoryMapper {

    /**
     * 查询指定用户的全部记忆（按创建时间正序，早定的规则排前面）。
     */
    List<UserMemoryRow> findAll(@Param("tenant") String tenant, @Param("user") String user);

    /**
     * 统计该用户记忆条数，用于上限校验。
     */
    int count(@Param("tenant") String tenant, @Param("user") String user);

    /**
     * 插入一条记忆；重复内容由唯一索引兜底。
     */
    int insert(@Param("tenant") String tenant, @Param("user") String user, @Param("content") String content);

    /**
     * 修改指定用户的一条记忆内容（按租户+用户+id 隔离，防止越权改别人的）。
     */
    int update(@Param("tenant") String tenant, @Param("user") String user, @Param("id") long id,
               @Param("content") String content);

    /**
     * 删除指定用户的某条记忆。
     */
    int delete(@Param("tenant") String tenant, @Param("user") String user, @Param("id") long id);
}
