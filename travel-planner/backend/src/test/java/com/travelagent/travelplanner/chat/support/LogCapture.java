package com.travelagent.travelplanner.chat.support;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import org.slf4j.LoggerFactory;

/** 捕获指定 logger 的日志事件，供结构化日志断言。 */
public final class LogCapture implements AutoCloseable {

    private final Logger logger;
    private final ListAppender<ILoggingEvent> appender;
    private final Level previousLevel;

    private LogCapture(Logger logger, ListAppender<ILoggingEvent> appender, Level previousLevel) {
        this.logger = logger;
        this.appender = appender;
        this.previousLevel = previousLevel;
    }

    /**
     * 挂到一个 logger 上开始捕获。
     *
     * @param loggerName logger 名
     * @return 捕获句柄，用完需要 close
     */
    public static LogCapture attach(String loggerName) {
        Logger logger = (Logger) LoggerFactory.getLogger(loggerName);
        Level previousLevel = logger.getLevel();
        logger.setLevel(Level.INFO);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        return new LogCapture(logger, appender, previousLevel);
    }

    /**
     * 当前已捕获的事件快照。
     *
     * @return 事件列表
     */
    public List<ILoggingEvent> events() {
        return List.copyOf(appender.list);
    }

    /**
     * 当前已捕获的日志行。
     *
     * @return 格式化后的消息列表
     */
    public List<String> lines() {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    /**
     * 等待包含指定片段的日志行出现。
     *
     * @param fragment 片段
     * @param timeoutMillis 超时毫秒
     * @return 超时前出现返回 true
     * @throws InterruptedException 等待被中断
     */
    public boolean await(String fragment, long timeoutMillis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (System.currentTimeMillis() < deadline) {
            if (find(fragment) != null) {
                return true;
            }
            Thread.sleep(10L);
        }
        return find(fragment) != null;
    }

    /**
     * 查找第一条包含指定片段的日志事件。
     *
     * @param fragment 片段
     * @return 事件，未出现时返回 null
     */
    public ILoggingEvent find(String fragment) {
        for (ILoggingEvent event : appender.list) {
            if (event.getFormattedMessage().contains(fragment)) {
                return event;
            }
        }
        return null;
    }

    @Override
    public void close() {
        logger.detachAppender(appender);
        appender.stop();
        logger.setLevel(previousLevel);
    }
}
