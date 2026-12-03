package com.joylin.waterkb.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 系统提示词配置的持久化入口：模板以 key-value 存库，支持后台编辑覆盖 classpath 默认值。
 */
@Mapper
public interface PromptConfigMapper {

    /**
     * 读取模板内容。
     */
    String findContent(@Param("key") String key);

    /**
     * 保存模板内容。
     */
    int upsert(@Param("key") String key, @Param("content") String content,
               @Param("updatedBy") String updatedBy);
}
