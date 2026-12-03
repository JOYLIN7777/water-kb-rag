package com.joylin.waterkb.controller;

import com.joylin.waterkb.dto.chat.ChatAttachmentSaveDTO;
import com.joylin.waterkb.mapper.ChatAttachmentMapper;
import com.joylin.waterkb.security.UserContext;
import com.joylin.waterkb.vo.chat.ChatVO.AttachmentSaveVO;
import com.joylin.waterkb.vo.chat.ChatVO.AttachmentVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 问答附件接口：图片存服务端 DB，前端只传 data URL，历史消息从服务端恢复。
 */
@RestController
@RequestMapping("/api/chat/attachments")
public class ChatAttachmentController {

    private final ChatAttachmentMapper mapper;

    public ChatAttachmentController(ChatAttachmentMapper mapper) {
        this.mapper = mapper;
    }

    /** 保存本轮附图，返回附件 id 列表（与图片顺序一致） */
    @PostMapping
    public AttachmentSaveVO save(@Valid @RequestBody ChatAttachmentSaveDTO body) {
        String sessionId = body.sessionId();
        List<String> images = body.images();
        if (images == null || images.isEmpty()) return new AttachmentSaveVO(List.of(), null);
        String user = UserContext.get().userId();
        String question = body.question() == null ? "" : body.question();
        java.util.List<Long> ids = new java.util.ArrayList<>();
        for (String image : images) {
            if (image == null || !image.startsWith("data:image/")) continue;
            String mime = image.substring(5, Math.max(5, image.indexOf(';')));
            int comma = image.indexOf(',');
            if (comma < 0) continue;
            mapper.insert(sessionId, user, "image", mime, image.substring(comma + 1), question);
            // 用 session 内序号作为引用，避免暴露自增 id
            ids.add((long) ids.size());
        }
        return new AttachmentSaveVO(ids, ids.size());
    }

    /** 读取会话的全部附件（按上传顺序），前端据此恢复历史消息中的图片 */
    @GetMapping
    public List<AttachmentVO> list(@RequestParam String sessionId) {
        List<AttachmentVO> rows = mapper.findBySession(sessionId, UserContext.get().userId());
        for (AttachmentVO row : rows) {
            String mime = row.getMimeType() == null ? "image/jpeg" : row.getMimeType();
            row.setMimeType(mime);
            row.setContent("data:" + mime + ";base64," + (row.getContent() == null ? "" : row.getContent()));
        }
        return rows;
    }
}
