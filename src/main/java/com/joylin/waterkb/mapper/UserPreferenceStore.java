package com.joylin.waterkb.mapper;

import com.joylin.waterkb.security.UserContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 用户级偏好存储（Redis，按租户+用户隔离）。
 * 沿用 ConversationTreeStore / RefreshTokenStore 的风格：StringRedisTemplate + try/catch 吞异常，
 * Redis 不可用时降级内存，保证偏好读写不影响主流程。
 */
@Component
public class UserPreferenceStore {

    private static final Logger log = LoggerFactory.getLogger(UserPreferenceStore.class);

    /**
     * 上下文窗口偏好键前缀。
     */
    private static final String CONTEXT_WINDOW = "water:pref:context-window:";

    /**
     * 系统默认上下文窗口。
     */
    public static final int DEFAULT_CONTEXT_WINDOW = 128000;

    private final StringRedisTemplate redis;
    private static final int MAX_FALLBACK_ENTRIES = 1000;

    private volatile boolean redisDown = false;

    /**
     * Redis不可用时的内存降级缓存。
     */
    private final ConcurrentHashMap<String, String> memoryFallback = new ConcurrentHashMap<>();

    public UserPreferenceStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /**
     * 读取指定用户的上下文窗口偏好；未设置或数据异常时返回 null（由调用方回落默认值）。
     *
     * @param tenant 租户/部门 key，空值按 default 处理
     * @param user   用户标识，空值按 anonymous 处理
     * @return 窗口 tokens；未设置返回 null
     */
    public Integer getContextWindow(String tenant, String user, Long modelId) {
        String key = key(CONTEXT_WINDOW, tenant, user, modelId);
        try {
            if (!redisDown) {
                String raw = redis.opsForValue().get(key);
                redisDown = false;   // 成功即自愈：Redis 抖动后不能永久不再读
                if (raw == null) {
                    return null;
                }
                return parse(raw);
            }
        } catch (Exception e) {
            redisDown = true;
            log.debug("Redis 不可用，上下文窗口偏好降级内存读取：{}", e.getMessage());
        }
        return parse(memoryFallback.get(key));
    }

    /**
     * 保存指定用户的上下文窗口偏好（永久保存，不设过期）。
     *
     * @param tenant 租户/部门 key
     * @param user   用户标识
     * @param window 窗口 tokens
     */
    public void saveContextWindow(String tenant, String user, Long modelId, int window) {
        String key = key(CONTEXT_WINDOW, tenant, user, modelId);
        String value = String.valueOf(window);
        try {
            if (!redisDown) {
                redis.opsForValue().set(key, value);
            }
            redisDown = false;
            memoryFallback.remove(key);
        } catch (Exception e) {
            redisDown = true;
            if (memoryFallback.size() >= MAX_FALLBACK_ENTRIES) {
                memoryFallback.clear();
            }
            memoryFallback.put(key, value);
            log.debug("Redis 不可用，上下文窗口偏好降级内存保存：{}", e.getMessage());
        }
    }

    /**
     * 清除指定用户的偏好，恢复系统默认值。
     *
     * @param tenant 租户/部门 key
     * @param user   用户标识
     */
    public void resetContextWindow(String tenant, String user, Long modelId) {
        String key = key(CONTEXT_WINDOW, tenant, user, modelId);
        memoryFallback.remove(key);
        try {
            if (!redisDown) {
                redis.delete(key);
            }
            redisDown = false;
        } catch (Exception e) {
            log.debug("清除上下文窗口偏好失败：{}", e.getMessage());
        }
    }

    /**
     * 读取当前用户偏好。
     */
    public Integer getContextWindowForCurrentUser(Long modelId) {
        UserContext.CurrentUser u = UserContext.get();
        return getContextWindow(u.tenantId(), u.userId(), modelId);
    }

    /**
     * 保存当前用户在指定模型下的偏好。
     */
    public void saveContextWindowForCurrentUser(Long modelId, int window) {
        UserContext.CurrentUser u = UserContext.get();
        saveContextWindow(u.tenantId(), u.userId(), modelId, window);
    }

    /**
     * 偏好键：租户 + 用户 + 模型，三者任一不同互不影响。
     */
    private String key(String prefix, String tenant, String user, Long modelId) {
        String t = tenant == null || tenant.isBlank() ? "default" : tenant.trim();
        String u = user == null || user.isBlank() ? "anonymous" : user.trim();
        String m = modelId == null ? "active" : String.valueOf(modelId);
        return prefix + t + ":" + u + ":" + m;
    }

    private Integer parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            int v = Integer.parseInt(raw.trim());
            return v > 0 ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
