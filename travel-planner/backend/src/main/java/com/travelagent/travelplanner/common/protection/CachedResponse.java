package com.travelagent.travelplanner.common.protection;

/**
 * 幂等接口第一次执行的响应快照。
 *
 * @param status HTTP 状态
 * @param contentType 响应内容类型
 * @param body 响应体
 */
public record CachedResponse(int status, String contentType, String body) {
}
