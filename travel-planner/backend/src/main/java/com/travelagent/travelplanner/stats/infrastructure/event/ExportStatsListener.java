package com.travelagent.travelplanner.stats.infrastructure.event;

import com.travelagent.travelplanner.itinerary.application.ExportCompletedEvent;
import com.travelagent.travelplanner.stats.application.StatsEventRecorder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 导出完成的统计订阅者：把业务侧的导出事件记成一条埋点。
 *
 * <p>放在统计模块里监听，而不是让业务模块反过来依赖统计，业务与统计之间只有一条事件线；
 * 埋点失败也只打日志，不能让用户下载文件失败。</p>
 */
@Component
public class ExportStatsListener {

    private static final Logger log = LoggerFactory.getLogger(ExportStatsListener.class);

    private final StatsEventRecorder statsEventRecorder;

    /**
     * 创建监听器。
     *
     * @param statsEventRecorder 埋点记录器
     */
    public ExportStatsListener(StatsEventRecorder statsEventRecorder) {
        this.statsEventRecorder = statsEventRecorder;
    }

    /**
     * 记录一次导出。
     *
     * @param event 导出完成事件
     */
    @EventListener
    public void onExportCompleted(ExportCompletedEvent event) {
        try {
            statsEventRecorder.recordExportCompleted(event.format(), null);
        } catch (RuntimeException exception) {
            log.warn("导出埋点失败，不影响文件下载：{}", exception.getMessage());
        }
    }
}
