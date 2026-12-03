package com.joylin.waterkb.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.joylin.waterkb.common.MetricsRecorder;
import com.joylin.waterkb.common.exception.BizException;
import com.joylin.waterkb.mapper.RefreshTokenStore;
import com.joylin.waterkb.mapper.UserStore;
import com.joylin.waterkb.mapper.UserStore.UserAccount;
import com.joylin.waterkb.security.LoginAttemptGuard;
import com.joylin.waterkb.security.UserContext;
import com.joylin.waterkb.vo.OperationResultVO;
import com.joylin.waterkb.vo.PasswordResetActionVO;
import com.joylin.waterkb.vo.auth.AuthVO.LoginVO;
import com.joylin.waterkb.vo.auth.AuthVO.MeVO;
import com.joylin.waterkb.vo.auth.AuthVO.PublicKeyVO;
import com.joylin.waterkb.vo.auth.AuthVO.TokenVO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.UUID;

/**
 * 认证业务服务。
 */
@Service
public class AuthService {

    private final JwtService jwt;
    private final UserStore users;
    private final RefreshTokenStore store;
    private final AuditService audit;
    private final PermissionService permissions;
    private final PasswordResetService passwordReset;
    private final LoginCryptoService crypto;
    private final LoginAttemptGuard loginGuard;
    private final MetricsRecorder metrics;
    private final long accessTtl;
    private final long refreshTtl;

    public AuthService(JwtService jwt, UserStore users, RefreshTokenStore store, AuditService audit,
                       PermissionService permissions, PasswordResetService passwordReset,
                       LoginCryptoService crypto, LoginAttemptGuard loginGuard,
                       MetricsRecorder metrics,
                       @Value("${security.auth.access-ttl-seconds:1800}") long accessTtl,
                       @Value("${security.auth.refresh-ttl-seconds:604800}") long refreshTtl) {
        this.jwt = jwt;
        this.users = users;
        this.store = store;
        this.audit = audit;
        this.permissions = permissions;
        this.passwordReset = passwordReset;
        this.crypto = crypto;
        this.loginGuard = loginGuard;
        this.metrics = metrics;
        this.accessTtl = accessTtl;
        this.refreshTtl = refreshTtl;
    }

    /**
     * 获取登录公钥。
     */
    public PublicKeyVO publicKey() {
        return new PublicKeyVO(crypto.publicKey(), "RSA-OAEP-SHA256");
    }

    /**
     * 登录。
     */
    public LoginVO login(Map<String, String> body, String remoteAddr) {
        String username = body == null ? null : body.get("username");
        if (loginGuard.isLocked(username)) {
            throw BizException.tooManyRequests("登录失败次数过多，请 15 分钟后再试");
        }
        String password = passwordOf(body, "password");
        UserAccount u = users.authenticate(username, password);
        if (u == null) {
            loginGuard.onFailure(username);
            metrics.loginFailure();
            audit.record(AuditService.of("default", username == null ? "anonymous" : username, "",
                    "POST /api/auth/login", "/api/auth/login", "Login failed",
                    remoteAddr, HttpStatus.UNAUTHORIZED.value(), 0, "DENIED"));
            UserAccount found = users.find(username);
            String message = (found != null && !found.enabled())
                    ? "账号已停用，请联系管理员" : "用户名或密码错误";
            throw BizException.unauthorized(message);
        }
        loginGuard.onSuccess(username);
        String accessJti = UUID.randomUUID().toString();
        String refreshJti = UUID.randomUUID().toString();
        String access = jwt.issue(u.username(), u.groups(), u.tenant(), accessTtl, "access", accessJti);
        String refresh = jwt.issue(u.username(), u.groups(), u.tenant(), refreshTtl, "refresh", refreshJti);
        store.saveRefresh(refreshJti, u.username(), refreshTtl);

        audit.record(AuditService.of(u.tenant(), u.username(), String.join(",", u.groups()),
                "POST /api/auth/login", "/api/auth/login", "Login success",
                remoteAddr, HttpStatus.OK.value(), 0, "ALLOW"));
        return new LoginVO(access, refresh, "Bearer", accessTtl,
                u.username(), u.displayName(), u.groups(), u.tenant());
    }

    /**
     * 刷新令牌。
     */
    public TokenVO refresh(Map<String, String> body) {
        String token = body == null ? null : body.get("refreshToken");
        UserContext.CurrentUser principal = token == null ? null : jwt.verify(token);
        JsonNode claims = jwt.parseClaimsUnverified(token);
        if (principal == null || claims == null || !"refresh".equals(claims.path("type").asText(""))) {
            throw BizException.unauthorized("无效或过期的刷新令牌");
        }
        String oldJti = claims.path("jti").asText("");
        if (!store.isRefreshValid(oldJti, principal.userId())) {
            throw BizException.unauthorized("刷新令牌已失效，请重新登录");
        }
        store.removeRefresh(oldJti);
        String accessJti = UUID.randomUUID().toString();
        String refreshJti = UUID.randomUUID().toString();
        String access = jwt.issue(principal.userId(), principal.groups(), principal.tenantId(),
                accessTtl, "access", accessJti);
        String refresh = jwt.issue(principal.userId(), principal.groups(), principal.tenantId(),
                refreshTtl, "refresh", refreshJti);
        store.saveRefresh(refreshJti, principal.userId(), refreshTtl);
        return new TokenVO(access, refresh, "Bearer", accessTtl);
    }

    /**
     * 登出。
     */
    public OperationResultVO logout(String authHeader, String remoteAddr) {
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String token = authHeader.substring(7).trim();
            // 先验签再取 jti，避免伪造 token 拉黑任意会话
            if (jwt.verify(token) != null) {
                JsonNode claims = jwt.parseClaimsUnverified(token);
                if (claims != null) {
                    String jti = claims.path("jti").asText(null);
                    long remaining = claims.path("exp").asLong(0) - System.currentTimeMillis() / 1000;
                    store.blacklist(jti, Math.max(0, remaining));
                }
            }
        }
        UserContext.CurrentUser u = UserContext.get();
        audit.record(AuditService.of(u.tenantId(), u.userId(), String.join(",", u.groups()),
                "POST /api/auth/logout", "/api/auth/logout", "Logout",
                remoteAddr, HttpStatus.OK.value(), 0, "ALLOW"));
        return new OperationResultVO("已退出登录");
    }

    /**
     * 当前身份。
     */
    public MeVO me() {
        UserContext.CurrentUser u = UserContext.get();
        UserAccount account = users.find(u.userId());
        return new MeVO(u.userId(), u.groups(), u.tenantId(), u.authType(), u.isAnonymous(),
                account == null ? null : account.displayName(),
                account == null ? null : account.gender(),
                account == null ? null : account.phone(),
                account == null ? null : account.avatar());
    }

    /**
     * 修改个人资料。
     */
    public OperationResultVO updateProfile(Map<String, String> body) {
        String me = UserContext.get().userId();
        if (me == null || me.isBlank()) {
            throw BizException.unauthorized("请先登录");
        }
        boolean ok = users.updateProfile(me, body.get("gender"), body.get("phone"), body.get("avatar"));
        if (!ok) {
            throw BizException.notFound("账号不存在");
        }
        return new OperationResultVO("个人资料已保存");
    }

    /**
     * 当前用户权限视图。
     */
    public Map<String, Object> permissions() {
        return permissions.currentPermissions();
    }

    /**
     * 修改密码。
     */
    public OperationResultVO changePassword(Map<String, String> body, String remoteAddr) {
        UserContext.CurrentUser u = UserContext.get();
        if (u.isAnonymous()) {
            throw BizException.unauthorized("请先登录");
        }
        String oldPwd = passwordOf(body, "oldPassword");
        String newPwd = passwordOf(body, "newPassword");
        boolean ok = users.changePassword(u.userId(), oldPwd, newPwd);
        audit.record(AuditService.of(u.tenantId(), u.userId(), String.join(",", u.groups()),
                "POST /api/auth/change-password", "/api/auth/change-password",
                ok ? "Password changed" : "Password change failed",
                remoteAddr, ok ? HttpStatus.OK.value() : HttpStatus.BAD_REQUEST.value(), 0,
                ok ? "ALLOW" : "DENIED"));
        if (!ok) {
            throw BizException.badRequest("原密码错误，或新密码长度不足 8 位");
        }
        return new OperationResultVO("密码已修改，请使用新密码下次登录");
    }

    /**
     * 提交密码重置申请。
     */
    public PasswordResetActionVO requestPasswordReset(Map<String, String> body, String remoteAddr) {
        String username = body == null ? null : body.get("username");
        passwordReset.request(username, remoteAddr);
        String who = username == null || username.isBlank() ? "anonymous" : username.trim().toLowerCase();
        audit.record(AuditService.of("default", who, "", "POST /api/auth/password-reset/request",
                "/api/auth/password-reset/request", "Password reset requested",
                remoteAddr, HttpStatus.OK.value(), 0, "ALLOW"));
        return new PasswordResetActionVO(
                "重置申请已提交。请联系系统管理员核身并获取重置码，拿到后在本页输入即可设置新密码。", null, 30);
    }

    /**
     * 凭重置码设置新密码。
     */
    public OperationResultVO confirmPasswordReset(Map<String, String> body, String remoteAddr) {
        String username = body == null ? null : body.get("username");
        String code = body == null ? null : body.get("code");
        String newPassword = passwordOf(body, "newPassword");
        String err = passwordReset.confirm(username, code, newPassword);
        String who = username == null || username.isBlank() ? "anonymous" : username.trim().toLowerCase();
        audit.record(AuditService.of("default", who, "", "POST /api/auth/password-reset/confirm",
                "/api/auth/password-reset/confirm",
                err == null ? "Password reset completed" : "Password reset failed",
                remoteAddr, err == null ? HttpStatus.OK.value() : HttpStatus.BAD_REQUEST.value(), 0,
                err == null ? "ALLOW" : "DENIED"));
        if (err != null) {
            throw BizException.badRequest(err);
        }
        return new OperationResultVO("密码已重置，请用新密码登录");
    }

    private String passwordOf(Map<String, String> body, String field) {
        if (body == null) {
            return null;
        }
        String value = body.get(field);
        return Boolean.parseBoolean(String.valueOf(body.get("encrypted"))) ? crypto.decrypt(value) : value;
    }
}
