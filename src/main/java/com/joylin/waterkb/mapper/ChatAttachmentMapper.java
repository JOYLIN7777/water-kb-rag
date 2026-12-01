package com.joylin.waterkb.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/**
 * 问答附件的持久化入口：图片存服务端，切会话/换设备都能恢复。
 */
@Mapper
public interface ChatAttachmentMapper {

    /** 保存一条附件（图片 base64） */
    int insert(@Param("sessionId") String sessionId, @Param("userId") String userId,
               @Param("fileName") String fileName, @Param("mimeType") String mimeType,
               @Param("content") String content, @Param("question") String question);

    /** 按会话读取全部附件，供历史消息恢复图片 */
    List<Map<String, Object>> findBySession(@Param("sessionId") String sessionId,
                                            @Param("userId") String userId);

    /** 删除会话时清理附件 */
    int deleteBySession(@Param("sessionId") String sessionId, @Param("userId") String userId);
}
