package com.joylin.waterkb.vo.auth;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 认证与身份出参。
 */
public final class AuthVO {

    private AuthVO() {
    }

    /**
     * 登录加密公钥。
     */
    public record PublicKeyVO(String publicKey, String algorithm) {
    }

    /**
     * 登录结果。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LoginVO(String accessToken, String refreshToken, String tokenType, Long expiresIn,
                          String user, String displayName, List<String> groups, String tenant) {
    }

    /**
     * 令牌刷新结果。
     */
    public record TokenVO(String accessToken, String refreshToken, String tokenType, Long expiresIn) {
    }

    /**
     * 演示令牌签发结果。
     */
    public record TokenIssueVO(String token, String tokenType, Long expiresIn, String user,
                               List<String> groups, String tenant) {
    }

    /**
     * 当前登录身份。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MeVO(String user, List<String> groups, String tenant, String authType,
                       Boolean anonymous, String displayName, String gender, String phone, String avatar) {
    }
}
