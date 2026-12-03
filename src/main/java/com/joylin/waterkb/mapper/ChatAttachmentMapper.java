package com.joylin.waterkb.mapper;

import com.joylin.waterkb.vo.chat.ChatVO.AttachmentVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 问答附件的持久化入口：图片存服务端，切会话/换设备都能恢复。
 */
@Mapper
public interface ChatAttachmentMapper {

    /**
     * 保存附件。
     */
    int insert(@Param("sessionId") String sessionId, @Param("userId") String userId,
               @Param("fileName") String fileName, @Param("mimeType") String mimeType,
               @Param("content") String content, @Param("question") String question);

    /**
     * 读取会话附件。
     */
    List<AttachmentVO> findBySession(@Param("sessionId") String sessionId,
                                     @Param("userId") String userId);

    /**
     * 删除会话附件。
     */
    int deleteBySession(@Param("sessionId") String sessionId, @Param("userId") String userId);
}
