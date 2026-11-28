package com.travelagent.travelplanner.tool.application;

import com.travelagent.travelplanner.domain.tool.ToolResult;
import com.travelagent.travelplanner.domain.tool.ToolProvenance;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证工具结果缓存的命中、过期与容量收敛。
 */
class ToolResultCacheTest {

    @Test
    @DisplayName("写入后可命中")
    void putThenHit() {
        ToolResultCache cache = new ToolResultCache();
        cache.put("k", result("A"), Duration.ofMinutes(10));

        Optional<ToolResultCache.CacheEntry> hit = cache.get("k");

        assertThat(hit).isPresent();
        assertThat(hit.get().value().data()).isEqualTo("A");
        assertThat(hit.get().stale()).isFalse();
    }

    @Test
    @DisplayName("未写入的键不命中")
    void missReturnsEmpty() {
        ToolResultCache cache = new ToolResultCache();
        assertThat(cache.get("none")).isEmpty();
    }

    @Test
    @DisplayName("过期后标记为过期但仍可取，用于降级兜底")
    void expiredEntryIsStale() {
        ToolResultCache cache = new ToolResultCache();
        cache.put("k", result("A"), Duration.ofMillis(1));
        sleep(5);

        Optional<ToolResultCache.CacheEntry> hit = cache.get("k");

        assertThat(hit).isPresent();
        assertThat(hit.get().stale()).isTrue();
    }

    @Test
    @DisplayName("超过保留窗口的条目被彻底丢弃")
    void veryOldEntryDropped() {
        ToolResultCache cache = new ToolResultCache();
        cache.put("k", result("A"), Duration.ofSeconds(-60 * 60));
        sleep(3);

        assertThat(cache.get("k")).isEmpty();
    }

    @Test
    @DisplayName("clear 清空全部缓存")
    void clearRemovesAll() {
        ToolResultCache cache = new ToolResultCache();
        cache.put("a", result("A"), Duration.ofMinutes(5));
        cache.put("b", result("B"), Duration.ofMinutes(5));

        cache.clear();

        assertThat(cache.size()).isZero();
    }

    @Test
    @DisplayName("容量上限生效，不会无限增长")
    void boundedByCapacity() {
        ToolResultCache cache = new ToolResultCache();
        for (int index = 0; index < 2100; index++) {
            cache.put("k" + index, result("v" + index), Duration.ofMinutes(5));
        }
        assertThat(cache.size()).isLessThanOrEqualTo(2048);
    }

    @Test
    @DisplayName("小写键区分大小写，不误命中")
    void keysAreCaseSensitive() {
        ToolResultCache cache = new ToolResultCache();
        cache.put("Key", result("A"), Duration.ofMinutes(5));
        assertThat(cache.get("key")).isEmpty();
    }

    @Test
    @DisplayName("覆盖写入取最新值")
    void overwriteWins() {
        ToolResultCache cache = new ToolResultCache();
        cache.put("k", result("old"), Duration.ofMinutes(5));
        cache.put("k", result("new"), Duration.ofMinutes(5));
        assertThat(cache.get("k").orElseThrow().value().data()).isEqualTo("new");
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private static ToolResult<String> result(String data) {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        return ToolResult.ok(data, ToolProvenance.fresh("测试源", now, now.plusSeconds(600)));
    }
}
