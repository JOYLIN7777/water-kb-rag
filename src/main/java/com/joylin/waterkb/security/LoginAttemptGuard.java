package com.joylin.waterkb.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 登录失败限流：连续失败达到阈值后锁定一段时间。
 */
@Component
public class LoginAttemptGuard {

    private static final Logger log = LoggerFactory.getLogger(LoginAttemptGuard.class);
    private static final int MAX_ATTEMPTS = 5;
    private static final Duration LOCK_DURATION = Duration.ofMinutes(15);
    private static final String KEY_PREFIX = "login:fail:";

    private final StringRedisTemplate redis;

    public LoginAttemptGuard(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /**
     * 当前账号是否已被锁定。
     */
    public boolean isLocked(String username) {
        try {
            String value = redis.opsForValue().get(key(username));
            return value != null && Integer.parseInt(value) >= MAX_ATTEMPTS;
        } catch (Exception e) {
            log.warn("登录失败计数读取失败，按未锁定处理：{}", e.getMessage());
            return false;
        }
    }

    /**
     * 记录一次登录失败。
     */
    public void onFailure(String username) {
        try {
            String cacheKey = key(username);
            Long count = redis.opsForValue().increment(cacheKey);
            if (count != null && count == 1L) {
                redis.expire(cacheKey, LOCK_DURATION);
            }
        } catch (Exception e) {
            log.warn("登录失败计数写入失败：{}", e.getMessage());
        }
    }

    /**
     * 登录成功后清空失败计数。
     */
    public void onSuccess(String username) {
        try {
            redis.delete(key(username));
        } catch (Exception e) {
            log.warn("登录失败计数清除失败：{}", e.getMessage());
        }
    }

    private String key(String username) {
        String name = username == null ? "anonymous" : username.trim().toLowerCase();
        return KEY_PREFIX + name;
    }
}
