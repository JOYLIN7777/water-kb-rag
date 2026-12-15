package com.joylin.waterkb.controller;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import io.swagger.v3.oas.annotations.Operation;

/**
 * React SPA 路由回退。
 */
@RestController
public class ConsolePageController {

    private static final Logger log = LoggerFactory.getLogger(ConsolePageController.class);

    /**
     * 首页模板缓存。
     */
    private byte[] indexHtml;

    @PostConstruct
    void loadIndex() {
        try {
            ClassPathResource resource = new ClassPathResource("static/index.html");
            if (resource.exists()) {
                indexHtml = resource.getContentAsByteArray();
            }
        } catch (IOException e) {
            log.warn("读取首页模板失败：{}", e.getMessage());
        }
    }

    @RequestMapping(value = {
            "/login.html", "/index.html",
            "/users.html", "/org.html", "/roles.html", "/perms.html",
            "/docs.html", "/models.html", "/sql-tools.html", "/usage.html", "/loginlogs.html", "/audit.html",
            "/manage.html", "/search.html", "/settings.html", "/profile.html",
            "/admin-profile.html", "/forgot.html", "/admin.html"
    })
    /**
     * SPA路由回退。
     */
    @Operation(summary = "SPA路由回退。")
    public ResponseEntity<byte[]> spaFallback() {
        if (indexHtml == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .contentType(MediaType.valueOf("text/html;charset=UTF-8"))
                .body(indexHtml);
    }
}
