package com.travelagent.travelplanner.itinerary.application;

/**
 * 行程导出成功后发布的事件。
 *
 * <p>业务模块只管「导出了一份文件」这件事，不直接依赖统计模块；统计模块自己订阅这个事件去记埋点，
 * 这样统计挂了也不会影响导出，两个模块互不牵连（之前是统计切面直接扒业务，方向反了）。</p>
 *
 * @param format 导出格式标识，写入大屏「导出格式分布」
 * @param fileName 文件名，便于排查
 */
public record ExportCompletedEvent(String format, String fileName) {
}
