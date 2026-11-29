package com.travelagent.travelplanner.itinerary.application.engine;

/**
 * 渲染产物。
 *
 * @param content 文件字节
 * @param contentType 内容类型
 * @param fileName 完整文件名
 * @param extension 扩展名
 */
public record RenderedDocument(byte[] content, String contentType, String fileName, String extension) {
}
