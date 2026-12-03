package com.joylin.waterkb.controller;

import com.joylin.waterkb.mapper.OrgStore;
import com.joylin.waterkb.vo.admin.AdminVO.OrgVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 组织名称字典，所有登录用户可读。
 */
@RestController
@RequestMapping("/api")
public class OrgController {

    private final OrgStore orgs;

    public OrgController(OrgStore orgs) {
        this.orgs = orgs;
    }

    @GetMapping("/orgs")
    public List<OrgVO> list() {
        return orgs.list();
    }
}
