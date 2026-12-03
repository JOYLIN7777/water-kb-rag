package com.joylin.waterkb.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/**
 * 账号表Mapper。
 */
@Mapper
public interface UserMapper {

    List<Map<String, Object>> listAll();

    /**
     * 按用户名查单个账号。
     */
    Map<String, Object> findByUsername(@Param("username") String username);

    /**
     * 按手机号查单个账号。
     */
    Map<String, Object> findByPhone(@Param("phone") String phone);

    /**
     * 账号总数。
     */
    long count();

    int upsert(@Param("username") String username, @Param("passwordHash") String passwordHash,
               @Param("groups") String groups, @Param("tenant") String tenant,
               @Param("displayName") String displayName, @Param("enabled") boolean enabled,
               @Param("gender") String gender, @Param("phone") String phone, @Param("avatar") String avatar);

    int delete(@Param("username") String username);
}
