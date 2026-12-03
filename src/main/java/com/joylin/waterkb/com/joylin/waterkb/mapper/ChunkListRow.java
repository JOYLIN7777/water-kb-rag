package com.joylin.waterkb.mapper;

import java.util.List;

/**
 * 文档分片清单行。
 */
public class ChunkListRow {

    private Integer total;
    private Boolean truncated;
    private List<ChunkItemRow> chunks;

    public Integer getTotal() {
        return total;
    }

    public void setTotal(Integer total) {
        this.total = total;
    }

    public Boolean getTruncated() {
        return truncated;
    }

    public void setTruncated(Boolean truncated) {
        this.truncated = truncated;
    }

    public List<ChunkItemRow> getChunks() {
        return chunks;
    }

    public void setChunks(List<ChunkItemRow> chunks) {
        this.chunks = chunks;
    }
}
