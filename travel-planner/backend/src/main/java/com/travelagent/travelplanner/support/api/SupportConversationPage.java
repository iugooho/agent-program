package com.travelagent.travelplanner.support.api;

import java.util.List;

/**
 * 后台会话列表的一页。
 *
 * @param items 本页会话
 * @param total 总数
 * @param page 页码，从 1 开始
 * @param size 每页条数
 */
public record SupportConversationPage(
        List<SupportConversationView> items,
        long total,
        int page,
        int size) {
}
