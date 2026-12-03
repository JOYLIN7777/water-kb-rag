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

    /**
     * 保存刷新令牌。
     */
    public void saveRefresh(String jti, String username, long ttlSeconds) {
        redis.opsForValue().set(REFRESH_PREFIX + jti, username, Duration.ofSeconds(ttlSeconds));
    }

    /**
     * 校验刷新令牌。
     */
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

    /**
     * 删除刷新令牌。
     */
    public void removeRefresh(String jti) {
        if (jti == null || jti.isBlank()) {
            return;
        }
        try { redis.delete(REFRESH_PREFIX + jti); }
        catch (Exception e) { log.warn("Redis 不可用，refresh 删除失败：{}", e.getMessage()); }
    }

    /**
     * 拉黑访问令牌。
     */
    public void blacklist(String jti, long ttlSeconds) {
        if (jti == null || jti.isBlank() || ttlSeconds <= 0) {
            return;
        }
        try { redis.opsForValue().set(BLACKLIST_PREFIX + jti, "1", Duration.ofSeconds(ttlSeconds)); }
        catch (Exception e) { log.warn("Redis 不可用，登出拉黑失败：{}", e.getMessage()); }
    }

    /**
     * 是否已拉黑。
     */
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
