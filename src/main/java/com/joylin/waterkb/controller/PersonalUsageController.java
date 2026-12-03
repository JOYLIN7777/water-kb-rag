package com.joylin.waterkb.controller;

import com.joylin.waterkb.service.UsageService;
import com.joylin.waterkb.vo.usage.UsageVO.SummaryVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import io.swagger.v3.oas.annotations.Operation;

/**
 * 个人中心用量接口。
 */
@RestController
@RequestMapping("/api/me")
public class PersonalUsageController {

    private final UsageService usage;

    public PersonalUsageController(UsageService usage) {
        this.usage = usage;
    }

    /**
     * 个人用量汇总。
     */
    @Operation(summary = "个人用量汇总。")
    @GetMapping("/usage")
    public SummaryVO usage() {
        return usage.personalSummary();
    }
}
