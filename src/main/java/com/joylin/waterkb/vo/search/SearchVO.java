package com.joylin.waterkb.vo.search;

import java.util.List;

/**
 * 检索实验出参。
 */
public final class SearchVO {

    private SearchVO() {
    }

    /**
     * 命中片段。
     */
    public record HitVO(String file, Object chunk, Object score, String text) {
    }

    /**
     * 当前检索身份。
     */
    public record IdentityVO(String user, List<String> groups) {
    }

    /**
     * 三种检索模式对比。
     */
    public record CompareVO(String question, IdentityVO identity,
                            List<HitVO> bm25, List<HitVO> knn, List<HitVO> hybrid) {
    }

    /**
     * 检索服务健康状态。
     */
    public record HealthVO(Boolean healthy) {
    }
}
