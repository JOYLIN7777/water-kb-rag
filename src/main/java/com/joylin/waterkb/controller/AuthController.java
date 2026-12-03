package com.joylin.waterkb.controller;

import com.joylin.waterkb.service.AuthService;
import com.joylin.waterkb.vo.OperationResultVO;
import com.joylin.waterkb.vo.PasswordResetActionVO;
import com.joylin.waterkb.vo.auth.AuthVO.LoginVO;
import com.joylin.waterkb.vo.auth.AuthVO.MeVO;
import com.joylin.waterkb.vo.auth.AuthVO.PublicKeyVO;
import com.joylin.waterkb.vo.auth.AuthVO.TokenIssueVO;
import com.joylin.waterkb.vo.auth.AuthVO.TokenVO;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 认证接口。
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService auth;

    public AuthController(AuthService auth) {
        this.auth = auth;
    }

    @GetMapping("/public-key")
    public PublicKeyVO publicKey() {
        return auth.publicKey();
    }

    @PostMapping("/login")
    public LoginVO login(@RequestBody Map<String, String> body, HttpServletRequest req) {
        return auth.login(body, req.getRemoteAddr());
    }

    @PostMapping("/refresh")
    public TokenVO refresh(@RequestBody Map<String, String> body) {
        return auth.refresh(body);
    }

    @PostMapping("/logout")
    public OperationResultVO logout(HttpServletRequest req) {
        return auth.logout(req.getHeader("Authorization"), req.getRemoteAddr());
    }

    @GetMapping("/me")
    public MeVO me() {
        return auth.me();
    }

    @PutMapping("/profile")
    public OperationResultVO updateProfile(@RequestBody Map<String, String> body) {
        return auth.updateProfile(body);
    }

    @GetMapping("/permissions")
    public Map<String, Object> permissions() {
        return auth.permissions();
    }

    @PostMapping("/change-password")
    public OperationResultVO changePassword(@RequestBody Map<String, String> body, HttpServletRequest req) {
        return auth.changePassword(body, req.getRemoteAddr());
    }

    @PostMapping("/password-reset/request")
    public PasswordResetActionVO requestPasswordReset(@RequestBody Map<String, String> body,
                                                      HttpServletRequest req) {
        return auth.requestPasswordReset(body, req.getRemoteAddr());
    }

    @PostMapping("/password-reset/confirm")
    public OperationResultVO confirmPasswordReset(@RequestBody Map<String, String> body,
                                                  HttpServletRequest req) {
        return auth.confirmPasswordReset(body, req.getRemoteAddr());
    }

    @PostMapping("/token")
    public TokenIssueVO token(@RequestParam String user,
                              @RequestParam(required = false, defaultValue = "") String groups,
                              @RequestParam(required = false, defaultValue = "default") String tenant,
                              @RequestParam(required = false, defaultValue = "3600") long ttlSeconds) {
        List<String> list = Arrays.stream(groups.split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).toList();
        return auth.issueDemoToken(user, list, tenant, ttlSeconds);
    }
}
