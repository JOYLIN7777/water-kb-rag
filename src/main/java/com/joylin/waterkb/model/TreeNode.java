package com.joylin.waterkb.model;

import java.util.List;
import java.util.Map;

/**
 * 消息树节点。
 */
public record TreeNode(
        /**
         * 节点标识。
         */
        String id,

        /**
         * 父节点标识。
         */
        String parentId,

        /**
         * 消息角色。
         */
        String role,

        /**
         * 消息正文。
         */
        String content,

        /**
         * 消息时间。
         */
        String ts,

        /**
         * 引用片段。
         */
        List<Map<String, Object>> sources,

        /**
         * 分支名称。
         */
        String branch,

        /**
         * 调用用量。
         */
        Map<String, Object> usage,

        /**
         * 本轮附带图片的文件名（按图片在提问中的先后顺序，仅文件名不含内容）。
         * 历史恢复靠它知道"这一轮到底带了几张图、叫什么"，避免按问题文本猜附件归属。
         */
        List<String> images) {

    /**
     * 构造消息树节点。
     */
    public TreeNode {
        sources = sources == null ? List.of() : sources;
        images = images == null ? List.of() : images;
    }

    /**
     * 兼容历史数据：Redis 里旧节点的 JSON 没有 images 字段，反序列化后为 null。
     */
    public TreeNode(String id, String parentId, String role, String content, String ts,
                    List<Map<String, Object>> sources, String branch, Map<String, Object> usage) {
        this(id, parentId, role, content, ts, sources, branch, usage, List.of());
    }
}
