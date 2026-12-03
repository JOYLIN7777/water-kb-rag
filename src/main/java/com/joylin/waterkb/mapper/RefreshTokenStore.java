package com.joylin.waterkb.mapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 令牌会话存储：refresh token 白名单 + access token 登出黑名单。
 *
 * 认证态一律 fail-closed：Redis 不可用时拒绝刷新/拒绝放行，
 * 绝不降级到单机内存——多实例下内存黑名单互不可见，会出现「登出后 token 仍有效」的越权窗口。
 */
@Component
public class RefreshTokenStore {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenStore.class);
    private static final String REFRESH_PREFIX = "water:auth:refresh:";
    private static final String BLACKLIST_PREFIX = "water:auth:blacklist:";

    private final StringRedisTemplate redis;

    public RefreshTokenStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** 保存 refresh token（jti -> username），带过期。Redis 不可用则抛出，由调用方处理 */
    public void saveRefresh(String jti, String username, long ttlSeconds) {
        redis.opsForValue().set(REFRESH_PREFIX + jti, username, Duration.ofSeconds(ttlSeconds));
    }

    /** 校验 refresh jti 是否有效且属于该用户；Redis 故障一律 false（fail-closed） */
    public boolean isRefreshValid(String jti, String username) {
        if (jti == null || jti.isBlank()) {
            return false;
        }
        try {
            String v = redis.opsForValue().get(REFRESH_PREFIX + jti);
            return v != null && v.equals(username);
        } catch (Exception e) {
            log.warn("Redis 不可用，refresh 校验 fail-closed：{}", e.getMessage());
            return false;
        }
    }

    /** 删除 refresh token（刷新轮换 / 登出） */
    public void removeRefresh(String jti) {
        if (jti == null || jti.isBlank()) {
            return;
        }
        try { redis.delete(REFRESH_PREFIX + jti); }
        catch (Exception e) { log.warn("Redis 不可用，refresh 删除失败：{}", e.getMessage()); }
    }

    /** 拉黑 access token，直到其自然过期（ttl<=0 不拉黑） */
    public void blacklist(String jti, long ttlSeconds) {
        if (jti == null || jti.isBlank() || ttlSeconds <= 0) {
            return;
        }
        try { redis.opsForValue().set(BLACKLIST_PREFIX + jti, "1", Duration.ofSeconds(ttlSeconds)); }
        catch (Exception e) { log.warn("Redis 不可用，登出拉黑失败：{}", e.getMessage()); }
    }

    /** 是否已登出拉黑；Redis 故障按「已拉黑」处理（fail-closed，宁可让用户重新登录） */
    public boolean isBlacklisted(String jti) {
        if (jti == null || jti.isBlank()) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(redis.hasKey(BLACKLIST_PREFIX + jti));
        } catch (Exception e) {
            log.warn("Redis 不可用，登出校验 fail-closed：{}", e.getMessage());
            return true;
        }
    }
}
