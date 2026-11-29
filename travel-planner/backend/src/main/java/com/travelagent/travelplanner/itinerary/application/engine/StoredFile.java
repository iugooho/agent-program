package com.travelagent.travelplanner.itinerary.application.engine;

/**
 * 已存储文件。
 *
 * @param path 存储路径
 * @param sizeBytes 字节数
 * @param checksum SHA-256 校验值
 */
public record StoredFile(String path, long sizeBytes, String checksum) {
}
