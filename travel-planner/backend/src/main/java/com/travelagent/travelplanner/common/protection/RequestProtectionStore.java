package com.travelagent.travelplanner.common.protection;

import java.time.Duration;
import java.util.Optional;

/** 幂等结果、处理锁和防重放 nonce 的存储端口。 */
public interface RequestProtectionStore {

    /**
     * 查询已完成的幂等响应。
     *
     * @param key 结果键
     * @return 响应快照
     */
    Optional<CachedResponse> findResult(String key);

    /**
     * 获取处理锁。
     *
     * @param key 锁键
     * @param ttl 锁有效期
     * @return 成功时返回锁令牌
     */
    Optional<String> acquireLock(String key, Duration ttl);

    /**
     * 保存成功响应。
     *
     * @param key 结果键
     * @param response 响应快照
     * @param ttl 保留时间
     */
    void saveResult(String key, CachedResponse response, Duration ttl);

    /**
     * 释放处理锁。
     *
     * @param key 锁键
     * @param token 当前请求持有的锁令牌
     */
    void releaseLock(String key, String token);

    /**
     * 消费一次性 nonce。
     *
     * @param key nonce 键
     * @param ttl 保留时间
     * @return true 表示首次使用
     */
    boolean consumeNonce(String key, Duration ttl);
}
