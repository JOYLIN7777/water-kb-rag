package com.joylin.waterkb.controller;

import com.joylin.waterkb.service.OrgAdminService;
import com.joylin.waterkb.vo.admin.AdminVO.OrgVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import io.swagger.v3.oas.annotations.Operation;

/**
 * 组织名称字典接口。
 */
@RestController
@RequestMapping("/api")
public class OrgController {

    private final OrgAdminService orgAdmin;

    public OrgController(OrgAdminService orgAdmin) {
        this.orgAdmin = orgAdmin;
    }

    /**
     * 组织清单。
     */
    @Operation(summary = "组织清单。")
    @GetMapping("/orgs")
    public List<OrgVO> list() {
        return orgAdmin.orgOptions();
    }
}
