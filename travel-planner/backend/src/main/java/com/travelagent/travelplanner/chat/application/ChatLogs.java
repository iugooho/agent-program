package com.travelagent.travelplanner.chat.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 会话与 SSE 的结构化运行日志（成员 B 的日志口径）。
 *
 * <p>每行以 {@code event=} 开头，后面是空格分隔的 {@code key=value}，方便 grep 和后续采集。
 * 只写主键、状态、计数和失败阶段，不写消息正文、会话标题等用户内容；{@code requestId}
 * 不重复写进正文，logback 的模式已把它打在行首，异步线程由调用方用
 * {@link com.travelagent.travelplanner.common.request.RequestContext#runWith} 恢复。</p>
 *
 * <p>等 A 的日志底座落地后，只需把 {@value #LOGGER_NAME} 这个 logger 接到统一采集，
 * 事件名与字段保持不变。</p>
 */
public final class ChatLogs {

    /** 会话与 SSE 事件统一使用的 logger，便于单独调整级别或路由。 */
    public static final String LOGGER_NAME = "com.travelagent.travelplanner.chat.events";

    /** done 帧已送达，正常结束。 */
    public static final String SSE_COMPLETED = "completed";
    /** 订阅的是已经完成的回复，直接补发 done 快照。 */
    public static final String SSE_SNAPSHOT_COMPLETED = "snapshot_completed";
    /** 订阅的是已经失败的回复，补发 error 快照。 */
    public static final String SSE_SNAPSHOT_FAILED = "snapshot_failed";
    /** 消息仍标记为生成中，但内存总线里已经没有这个通道。 */
    public static final String SSE_STALE = "stale";
    /** 生成过程中失败，error 帧已送达。 */
    public static final String SSE_GENERATION_FAILED = "generation_failed";
    /** 客户端主动断开（容器触发完成回调，且没有送过终止帧）。 */
    public static final String SSE_CLIENT_CLOSED = "client_closed";
    /** 连接超过配置的超时时间。 */
    public static final String SSE_TIMEOUT = "timeout";
    /** 容器报告异步错误。 */
    public static final String SSE_ERROR = "error";
    /** 写事件或心跳失败，通常意味着浏览器已经断开。 */
    public static final String SSE_SEND_FAILED = "send_failed";

    private static final Logger log = LoggerFactory.getLogger(LOGGER_NAME);

    private ChatLogs() {
    }

    /**
     * 会话创建成功。
     *
     * @param userId 当前用户
     * @param conversationId 新会话主键
     * @param titleLength 标题字符数，只记长度不记内容
     */
    public static void sessionCreated(long userId, long conversationId, int titleLength) {
        log.info("event=chat.session.created userId={} conversationId={} titleLength={}",
                userId, conversationId, titleLength);
    }

    /**
     * 会话软删除成功。
     *
     * @param userId 当前用户
     * @param conversationId 被删除的会话主键
     */
    public static void sessionDeleted(long userId, long conversationId) {
        log.info("event=chat.session.deleted userId={} conversationId={}", userId, conversationId);
    }

    /**
     * 消息落库失败。
     *
     * @param stage 失败阶段，如 insert_user_message / flush_content / complete_reply
     * @param role 消息角色，USER 或 ASSISTANT
     * @param userId 当前用户
     * @param conversationId 会话主键
     * @param messageId 消息主键，插入阶段失败时为空
     * @param cause 原始异常，随日志打印堆栈
     */
    public static void messagePersistFailed(
            String stage,
            String role,
            long userId,
            long conversationId,
            Long messageId,
            Throwable cause) {
        log.error("event=chat.message.persist_failed stage={} role={} userId={} conversationId={}"
                        + " messageId={}",
                stage,
                role,
                userId,
                conversationId,
                messageId == null ? "-" : messageId,
                cause);
    }

    /**
     * 建立或恢复一条助手回复的 SSE 订阅。
     *
     * @param userId 当前用户
     * @param conversationId 会话主键
     * @param messageId 助手消息主键
     * @param afterSequence 从哪个序号之后开始接收
     * @param resumed 是否属于断线重连（生成中或带 Last-Event-ID）
     * @param status 订阅时消息的落库状态
     */
    public static void chatStreamOpened(
            long userId,
            long conversationId,
            long messageId,
            long afterSequence,
            boolean resumed,
            String status) {
        log.info("event=chat.sse.opened stream=chat userId={} conversationId={} messageId={}"
                        + " afterSequence={} resumed={} status={}",
                userId, conversationId, messageId, afterSequence, resumed, status);
    }

    /**
     * 订阅时回放了历史增量，记录回放条数用于判断是否真的续上了。
     *
     * @param userId 当前用户
     * @param conversationId 会话主键
     * @param messageId 助手消息主键
     * @param afterSequence 客户端声明的最后序号
     * @param replayedChunks 实际回放的增量条数
     */
    public static void chatStreamReplayed(
            long userId,
            long conversationId,
            long messageId,
            long afterSequence,
            long replayedChunks) {
        log.info("event=chat.sse.replayed stream=chat userId={} conversationId={} messageId={}"
                        + " afterSequence={} replayedChunks={}",
                userId, conversationId, messageId, afterSequence, replayedChunks);
    }

    /**
     * 一条助手回复的 SSE 订阅结束。
     *
     * @param userId 当前用户
     * @param conversationId 会话主键
     * @param messageId 助手消息主键
     * @param reason 结束原因，取 {@code SSE_*} 常量
     * @param durationMillis 从建立订阅到结束的毫秒数
     * @param sentChunks 成功送达的增量条数（含回放）
     * @param lastSequence 最后送达的增量序号，没有增量时为 0
     */
    public static void chatStreamClosed(
            long userId,
            long conversationId,
            long messageId,
            String reason,
            long durationMillis,
            long sentChunks,
            long lastSequence) {
        String line = "event=chat.sse.closed stream=chat userId={} conversationId={} messageId={}"
                + " reason={} durationMs={} sentChunks={} lastSequence={}";
        Object[] fields = {
            userId, conversationId, messageId, reason, durationMillis, sentChunks, lastSequence
        };
        if (SSE_COMPLETED.equals(reason) || SSE_SNAPSHOT_COMPLETED.equals(reason)) {
            log.info(line, fields);
        } else {
            log.warn(line, fields);
        }
    }

    /**
     * 建立一条规划进度 SSE 订阅。
     *
     * @param userId 当前用户
     * @param tripId 规划请求主键
     * @param stage 订阅时的当前阶段枚举名
     * @param status 订阅时的当前阶段状态枚举名
     */
    public static void progressStreamOpened(long userId, long tripId, String stage, String status) {
        log.info("event=chat.sse.opened stream=progress userId={} tripId={} stage={} status={}",
                userId, tripId, stage, status);
    }

    /**
     * 一条规划进度 SSE 订阅结束。
     *
     * @param userId 当前用户
     * @param tripId 规划请求主键
     * @param reason 结束原因，取 {@code SSE_*} 常量
     * @param durationMillis 从建立订阅到结束的毫秒数
     * @param sentEvents 成功送达的事件条数
     */
    public static void progressStreamClosed(
            long userId, long tripId, String reason, long durationMillis, long sentEvents) {
        String line = "event=chat.sse.closed stream=progress userId={} tripId={} reason={}"
                + " durationMs={} sentEvents={}";
        Object[] fields = {userId, tripId, reason, durationMillis, sentEvents};
        if (SSE_COMPLETED.equals(reason) || SSE_SNAPSHOT_COMPLETED.equals(reason)) {
            log.info(line, fields);
        } else {
            log.warn(line, fields);
        }
    }
}
