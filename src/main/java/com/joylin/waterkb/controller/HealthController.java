package com.joylin.waterkb.controller;

import com.joylin.waterkb.mapper.SchemaSeedMapper;
import com.joylin.waterkb.service.EsIndexService;
import com.joylin.waterkb.vo.system.SystemVO.HealthComponentsVO;
import com.joylin.waterkb.vo.system.SystemVO.HealthVO;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.function.BooleanSupplier;

/**
 * 综合健康检查：一次返回 ES、PostgreSQL、Redis 的连通状态。
 */
@RestController
@RequestMapping("/api/health")
public class HealthController {

    private final EsIndexService es;
    private final SchemaSeedMapper seedMapper;
    private final StringRedisTemplate redis;

    public HealthController(EsIndexService es, SchemaSeedMapper seedMapper, StringRedisTemplate redis) {
        this.es = es;
        this.seedMapper = seedMapper;
        this.redis = redis;
    }

    @GetMapping
    public HealthVO health() {
        HealthComponentsVO components = new HealthComponentsVO(
                probe(es::healthy),
                probe(() -> seedMapper.ping() == 1),
                probe(() -> {
                    redis.hasKey("__health_probe__");
                    return true;
                }));
        boolean allUp = Boolean.TRUE.equals(components.es())
                && Boolean.TRUE.equals(components.db())
                && Boolean.TRUE.equals(components.redis());
        return new HealthVO(allUp ? "UP" : "DOWN", components);
    }

    private boolean probe(BooleanSupplier p) {
        try {
            return p.getAsBoolean();
        } catch (Exception e) {
            return false;
        }
    }
}
