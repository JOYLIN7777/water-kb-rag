package com.joylin.waterkb.controller;

import com.joylin.waterkb.security.Permission;
import com.joylin.waterkb.security.RequirePermission;
import com.joylin.waterkb.service.UsageService;
import com.joylin.waterkb.vo.usage.UsageVO.RecordsVO;
import com.joylin.waterkb.vo.usage.UsageVO.SummaryVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import io.swagger.v3.oas.annotations.Operation;

/**
 * 用量统计接口。
 */
@RestController
@RequestMapping("/api/usage")
@RequirePermission(Permission.USAGE_READ)
public class UsageController {

    private final UsageService usage;

    public UsageController(UsageService usage) {
        this.usage = usage;
    }

    /**
     * 用量汇总。
     */
    @Operation(summary = "用量汇总。")
    @GetMapping("/summary")
    public SummaryVO summary() {
        return usage.summary();
    }

    /**
     * 调用明细。
     */
    @Operation(summary = "调用明细。")
    @GetMapping("/records")
    public RecordsVO records(@RequestParam(defaultValue = "today") String scope,
                             @RequestParam(defaultValue = "200") int limit,
                             @RequestParam(required = false) String month,
                             @RequestParam(required = false) String date,
                             @RequestParam(defaultValue = "1") int pageNum,
                             @RequestParam(required = false) Integer pageSize,
                             @RequestParam(required = false) String filterUser,
                             @RequestParam(required = false) String filterModel) {
        return usage.records(scope, limit, month, date, pageNum, pageSize, filterUser, filterModel);
    }
}
