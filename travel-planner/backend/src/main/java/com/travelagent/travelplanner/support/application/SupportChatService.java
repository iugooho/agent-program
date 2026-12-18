package com.travelagent.travelplanner.support.application;

import java.util.List;
import java.util.regex.Pattern;

import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.support.api.SupportConversationPage;
import com.travelagent.travelplanner.support.api.SupportConversationView;
import com.travelagent.travelplanner.support.api.SupportMessageView;
import com.travelagent.travelplanner.support.infrastructure.persistence.SupportConversationInsert;
import com.travelagent.travelplanner.support.infrastructure.persistence.SupportConversationRow;
import com.travelagent.travelplanner.support.infrastructure.persistence.SupportMapper;
import com.travelagent.travelplanner.support.infrastructure.persistence.SupportMessageInsert;
import com.travelagent.travelplanner.support.infrastructure.persistence.SupportMessageRow;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 用户与管理员之间的客服聊天。
 *
 * <p>这里只管「存」和「取」，推送交给 {@link SupportRealtimePublisher}：消息先落库再推，
 * 前端收到推送才渲染。反过来先推后存的话，用户看到消息、刷新页面却没了，比慢半秒严重得多。</p>
 *
 * <p>权限在这一层统一判：用户只能读自己的会话，管理员能读全部。控制器只负责取当前登录人，
 * 不信任请求体里的 userId——否则任何一个登录用户都能往别人会话里读或写。</p>
 */
@Service
public class SupportChatService {

    /** 单条消息上限，与 support_message.content 列宽一致。 */
    private static final int CONTENT_MAX = 2000;

    /** 单次拉取上限，防止前端一次要一万条。 */
    private static final int MESSAGE_LIMIT_MAX = 100;

    private static final String ROLE_USER = "USER";
    private static final String ROLE_ADMIN = "ADMIN";

    /** 内容类型：纯文本。 */
    private static final String TYPE_TEXT = "TEXT";

    /** 内容类型：表情，{@code content} 里存表情 id。 */
    private static final String TYPE_STICKER = "STICKER";

    /**
     * 表情 id 的形状：小写字母、数字和连字符。
     *
     * <p>只放行这个形状，而不是把前端传来的字符串原样存下来：表情最终会变成
     * 页面上的资源路径，允许斜杠、点、冒号就等于给了一个能拼出任意地址的入口。</p>
     */
    private static final Pattern STICKER_ID = Pattern.compile("^[a-z0-9-]{1,32}$");

    private final SupportMapper supportMapper;
    private final SupportRealtimePublisher publisher;

    /**
     * 构造服务。
     *
     * @param supportMapper 会话与消息读写
     * @param publisher 实时推送
     */
    public SupportChatService(SupportMapper supportMapper, SupportRealtimePublisher publisher) {
        this.supportMapper = supportMapper;
        this.publisher = publisher;
    }

    /**
     * 取用户当前进行中的会话，没有就开一个。
     *
     * <p>打开即视为读过：用户点开面板时重置自己这侧未读，避免红点一直挂着。</p>
     *
     * @param userId 当前用户
     * @return 会话摘要
     */
    @Transactional(rollbackFor = Exception.class)
    public SupportConversationView openForUser(long userId) {
        SupportConversationRow existing = supportMapper.findOpenByUser(userId);
        long conversationId;
        if (existing == null) {
            SupportConversationInsert insert = new SupportConversationInsert(userId);
            supportMapper.insertConversation(insert);
            conversationId = insert.getId();
        } else {
            conversationId = existing.id();
            supportMapper.resetUnread(conversationId, "user");
        }
        return SupportConversationView.from(supportMapper.findById(conversationId));
    }

    /**
     * 取某个会话的消息。
     *
     * @param conversationId 会话
     * @param afterId 增量游标，0 表示从头，但只返回最近一页
     * @param limit 条数
     * @param requesterId 请求人
     * @param admin 是否管理员
     * @return 消息列表，按 id 升序
     */
    public List<SupportMessageView> messages(
            long conversationId,
            Long afterId,
            int limit,
            long requesterId,
            boolean admin) {
        SupportConversationRow conversation = requireConversation(conversationId);
        if (!admin && conversation.userId() != requesterId) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        int effectiveLimit = Math.max(1, Math.min(limit, MESSAGE_LIMIT_MAX));
        long cursor = afterId == null ? 0L : Math.max(0L, afterId);
        List<SupportMessageRow> rows = supportMapper.messagesAfter(conversationId, cursor, effectiveLimit);
        return rows.stream().map(SupportMessageView::from).toList();
    }

    /**
     * 标记某一侧已读。
     *
     * @param conversationId 会话
     * @param requesterId 请求人
     * @param admin 是否管理员
     */
    public void markRead(long conversationId, long requesterId, boolean admin) {
        SupportConversationRow conversation = requireConversation(conversationId);
        if (!admin && conversation.userId() != requesterId) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        supportMapper.resetUnread(conversationId, admin ? "admin" : "user");
    }

    /**
     * 用户发一条消息。
     *
     * @param userId 发送人
     * @param conversationId 会话，为空则用（或新建）自己的进行中会话
     * @param content 正文
     * @param contentType 内容类型，为空按 TEXT
     * @param clientMsgId 幂等键，可为空
     * @return 落库后的消息
     */
    @Transactional(rollbackFor = Exception.class)
    public SupportMessageView sendFromUser(
            long userId,
            Long conversationId,
            String content,
            String contentType,
            String clientMsgId) {
        long targetId;
        if (conversationId == null) {
            targetId = openForUser(userId).id();
        } else {
            SupportConversationRow conversation = requireConversation(conversationId);
            if (conversation.userId() != userId) {
                throw new BusinessException(ErrorCode.FORBIDDEN);
            }
            if (!"OPEN".equals(conversation.status())) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "会话已结束，请重新发起咨询");
            }
            targetId = conversationId;
        }
        SupportMessageView message = persist(targetId, userId, ROLE_USER, content, contentType, clientMsgId);
        supportMapper.touchConversation(targetId);
        supportMapper.incrementUnreadForAdmin(targetId);
        publisher.pushToUser(userId, message);
        publisher.pushMessageToAdmins(message);
        publisher.pushToAdmins(SupportConversationView.from(supportMapper.findById(targetId)));
        return message;
    }

    /**
     * 管理员回一条消息。第一次回复顺手接管会话。
     *
     * @param adminId 管理员
     * @param conversationId 会话
     * @param content 正文
     * @param contentType 内容类型，为空按 TEXT
     * @param clientMsgId 幂等键，可为空
     * @return 落库后的消息
     */
    @Transactional(rollbackFor = Exception.class)
    public SupportMessageView sendFromAdmin(
            long adminId,
            long conversationId,
            String content,
            String contentType,
            String clientMsgId) {
        SupportConversationRow conversation = requireConversation(conversationId);
        if (!"OPEN".equals(conversation.status())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "会话已结束，无法继续回复");
        }
        if (conversation.assigneeId() == null) {
            supportMapper.claim(conversationId, adminId);
        }
        SupportMessageView message = persist(conversationId, adminId, ROLE_ADMIN, content, contentType, clientMsgId);
        supportMapper.touchConversation(conversationId);
        supportMapper.incrementUnreadForUser(conversationId);
        publisher.pushToUser(conversation.userId(), message);
        publisher.pushMessageToAdmins(message);
        publisher.pushToAdmins(SupportConversationView.from(supportMapper.findById(conversationId)));
        return message;
    }

    /**
     * 后台会话列表。
     *
     * @param status 状态，为空则全部
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 一页会话
     */
    public SupportConversationPage page(String status, int page, int size) {
        int effectivePage = Math.max(1, page);
        int effectiveSize = Math.max(1, Math.min(size, 50));
        long total = supportMapper.countConversations(status);
        List<SupportConversationView> items = supportMapper
                .pageConversations(status, effectiveSize, (effectivePage - 1) * effectiveSize)
                .stream()
                .map(SupportConversationView::from)
                .toList();
        return new SupportConversationPage(items, total, effectivePage, effectiveSize);
    }

    /**
     * 管理员接管会话。
     *
     * @param conversationId 会话
     * @param adminId 管理员
     * @return 更新后的会话摘要
     */
    @Transactional(rollbackFor = Exception.class)
    public SupportConversationView claim(long conversationId, long adminId) {
        requireConversation(conversationId);
        supportMapper.claim(conversationId, adminId);
        SupportConversationView view = SupportConversationView.from(supportMapper.findById(conversationId));
        publisher.pushToAdmins(view);
        return view;
    }

    /**
     * 结束会话。
     *
     * @param conversationId 会话
     * @return 更新后的会话摘要
     */
    @Transactional(rollbackFor = Exception.class)
    public SupportConversationView close(long conversationId) {
        requireConversation(conversationId);
        supportMapper.close(conversationId);
        SupportConversationView view = SupportConversationView.from(supportMapper.findById(conversationId));
        publisher.pushToAdmins(view);
        return view;
    }

    /** 落库并处理幂等：同一个 clientMsgId 重复到达时直接返回原消息，不重复推。 */
    private SupportMessageView persist(
            long conversationId,
            long senderId,
            String role,
            String rawContent,
            String rawContentType,
            String clientMsgId) {
        String content = rawContent == null ? "" : rawContent.trim();
        String contentType = normalizeContentType(rawContentType);
        if (content.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    TYPE_STICKER.equals(contentType) ? "表情内容为空" : "消息内容不能为空");
        }
        if (TYPE_STICKER.equals(contentType)) {
            if (!STICKER_ID.matcher(content).matches()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "表情不存在");
            }
        } else if (content.length() > CONTENT_MAX) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "单条消息不能超过 2000 字");
        }
        if (clientMsgId != null && !clientMsgId.isBlank()) {
            SupportMessageRow existing = supportMapper.findMessageByClientId(conversationId, clientMsgId);
            if (existing != null) {
                return SupportMessageView.from(existing);
            }
        }
        SupportMessageInsert insert = new SupportMessageInsert(
                conversationId, senderId, role, content, contentType, blankToNull(clientMsgId));
        try {
            supportMapper.insertMessage(insert);
        } catch (DuplicateKeyException duplicate) {
            // 并发重发撞上唯一索引：以先落库的那条为准
            SupportMessageRow existing = supportMapper.findMessageByClientId(conversationId, clientMsgId);
            if (existing != null) {
                return SupportMessageView.from(existing);
            }
            throw duplicate;
        }
        // 时间以数据库为准：返回给前端的这条要能直接用，不能让它显示成 1970 或本地时钟
        return SupportMessageView.from(supportMapper.findMessageById(insert.getId()));
    }

    private SupportConversationRow requireConversation(long conversationId) {
        SupportConversationRow row = supportMapper.findById(conversationId);
        if (row == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "会话不存在");
        }
        return row;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /** 未知类型一律按 TEXT：多存一个类型不吃亏，拒绝整条消息反而更难解释。 */
    private static String normalizeContentType(String raw) {
        return raw != null && TYPE_STICKER.equalsIgnoreCase(raw.trim()) ? TYPE_STICKER : TYPE_TEXT;
    }
}
