package com.joylin.waterkb.controller;

import com.joylin.waterkb.service.HealthService;
import com.joylin.waterkb.vo.system.SystemVO.HealthVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import io.swagger.v3.oas.annotations.Operation;

/**
 * 健康检查接口。
 */
@RestController
@RequestMapping("/api/health")
public class HealthController {

    private final HealthService health;

    public HealthController(HealthService health) {
        this.health = health;
    }

    /**
     * 健康检查。
     */
    @Operation(summary = "健康检查。")
    @GetMapping
    public HealthVO health() {
        return health.health();
    }
}
