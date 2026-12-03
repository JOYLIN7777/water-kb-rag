package com.joylin.waterkb.service;

import com.joylin.waterkb.mapper.SchemaSeedMapper;
import com.joylin.waterkb.vo.system.SystemVO.HealthComponentsVO;
import com.joylin.waterkb.vo.system.SystemVO.HealthVO;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.function.BooleanSupplier;

/**
 * 健康检查服务。
 */
@Service
public class HealthService {

    private final EsIndexService es;
    private final SchemaSeedMapper seedMapper;
    private final StringRedisTemplate redis;

    public HealthService(EsIndexService es, SchemaSeedMapper seedMapper, StringRedisTemplate redis) {
        this.es = es;
        this.seedMapper = seedMapper;
        this.redis = redis;
    }

    /**
     * 各组件健康状态。
     */
    public HealthVO health() {
        HealthComponentsVO components = new HealthComponentsVO(
                probe(es::healthy),
                probe(() -> seedMapper.ping() == 1),
                probe(() -> redis.hasKey("__health_probe__") != null));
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
