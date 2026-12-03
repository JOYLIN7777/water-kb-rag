package com.joylin.waterkb.controller;

import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.security.RequirePermission;
import com.joylin.waterkb.security.UserContext;
import com.joylin.waterkb.service.EsHybridSearchService;
import com.joylin.waterkb.service.EsIndexService;
import com.joylin.waterkb.vo.search.SearchVO.CompareVO;
import com.joylin.waterkb.vo.search.SearchVO.HealthVO;
import com.joylin.waterkb.vo.search.SearchVO.HitVO;
import com.joylin.waterkb.vo.search.SearchVO.IdentityVO;
import org.springframework.ai.document.Document;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import io.swagger.v3.oas.annotations.Operation;

/**
 * 检索实验接口：同一问题跑三种检索模式对比并返回当前权限上下文。
 */
@RestController
@RequestMapping("/api/search")
public class SearchController {

    private final EsHybridSearchService hybrid;
    private final EsIndexService es;

    public SearchController(EsHybridSearchService hybrid, EsIndexService es) {
        this.hybrid = hybrid;
        this.es = es;
    }

    /**
     * 检索模式对比。
     */
    @Operation(summary = "检索模式对比。")
    @RequirePermission(Permission.SEARCH_USE)
    @GetMapping("/compare")
    public CompareVO compare(@RequestParam String q) {
        UserContext.CurrentUser u = UserContext.get();
        return new CompareVO(q, new IdentityVO(u.userId(), u.groups()),
                toHits(hybrid.search(q, EsHybridSearchService.Mode.BM25)),
                toHits(hybrid.search(q, EsHybridSearchService.Mode.KNN)),
                toHits(hybrid.search(q, EsHybridSearchService.Mode.HYBRID)));
    }

    /**
     * ES健康状态。
     */
    @Operation(summary = "ES健康状态。")
    @GetMapping("/health")
    public HealthVO health() {
        return new HealthVO(es.healthy());
    }

    private List<HitVO> toHits(List<Document> docs) {
        return docs.stream().limit(5).map(d -> {
            Map<String, Object> meta = d.getMetadata() == null ? Map.of() : d.getMetadata();
            String text = d.getText() == null ? "" : d.getText();
            return new HitVO(
                    String.valueOf(meta.getOrDefault("fileName", "")),
                    meta.getOrDefault("chunkIndex", 0),
                    meta.getOrDefault("score", 0),
                    text.length() > 120 ? text.substring(0, 120) + "…" : text);
        }).toList();
    }
}
