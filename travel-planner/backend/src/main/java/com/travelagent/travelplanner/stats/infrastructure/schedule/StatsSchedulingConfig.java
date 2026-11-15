package com.travelagent.travelplanner.stats.infrastructure.schedule;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 打开定时任务支持：聚合任务依赖 @Scheduled，主类上原本没有开。 */
@Configuration
@EnableScheduling
public class StatsSchedulingConfig {
}
