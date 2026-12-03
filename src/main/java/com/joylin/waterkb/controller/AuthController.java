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

    /**
     * 登录公钥。
     */
    @GetMapping("/public-key")
    public PublicKeyVO publicKey() {
        return auth.publicKey();
    }

    /**
     * 登录。
     */
    @PostMapping("/login")
    public LoginVO login(@RequestBody Map<String, String> body, HttpServletRequest req) {
        return auth.login(body, req.getRemoteAddr());
    }

    /**
     * 刷新令牌。
     */
    @PostMapping("/refresh")
    public TokenVO refresh(@RequestBody Map<String, String> body) {
        return auth.refresh(body);
    }

    /**
     * 登出。
     */
    @PostMapping("/logout")
    public OperationResultVO logout(HttpServletRequest req) {
        return auth.logout(req.getHeader("Authorization"), req.getRemoteAddr());
    }

    /**
     * 当前身份。
     */
    @GetMapping("/me")
    public MeVO me() {
        return auth.me();
    }

    /**
     * 修改个人资料。
     */
    @PutMapping("/profile")
    public OperationResultVO updateProfile(@RequestBody Map<String, String> body) {
        return auth.updateProfile(body);
    }

    /**
     * 当前用户权限视图。
     */
    @GetMapping("/permissions")
    public Map<String, Object> permissions() {
        return auth.permissions();
    }

    /**
     * 修改密码。
     */
    @PostMapping("/change-password")
    public OperationResultVO changePassword(@RequestBody Map<String, String> body, HttpServletRequest req) {
        return auth.changePassword(body, req.getRemoteAddr());
    }

    /**
     * 提交密码重置申请。
     */
    @PostMapping("/password-reset/request")
    public PasswordResetActionVO requestPasswordReset(@RequestBody Map<String, String> body,
                                                      HttpServletRequest req) {
        return auth.requestPasswordReset(body, req.getRemoteAddr());
    }

    /**
     * 凭重置码设置新密码。
     */
    @PostMapping("/password-reset/confirm")
    public OperationResultVO confirmPasswordReset(@RequestBody Map<String, String> body,
                                                  HttpServletRequest req) {
        return auth.confirmPasswordReset(body, req.getRemoteAddr());
    }

    /**
     * 签发演示令牌。
     */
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
