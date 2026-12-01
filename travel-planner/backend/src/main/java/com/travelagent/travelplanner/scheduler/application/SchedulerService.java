package com.travelagent.travelplanner.scheduler.application;

import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.scheduler.domain.ManualRunResult;
import com.travelagent.travelplanner.scheduler.domain.ScheduledJob;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.FixedRateTask;
import org.springframework.scheduling.config.IntervalTask;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.Task;
import org.springframework.scheduling.config.TaskExecutionOutcome;
import org.springframework.stereotype.Service;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

/**
 * 定时任务治理：把容器里已注册的任务摊开给运维看，并支持手动补跑一次。
 *
 * <p>为什么读容器而不是自己维护一张任务表：{@code @Scheduled} 是声明式的，
 * 手抄一遍清单必然和代码漂移；Spring 6 起 {@code ScheduledTask} 直接暴露了下次触发时间
 * 与上次执行结果（含异常），拿现成的一手数据比自己埋点准。</p>
 *
 * <p>Spring 6.2 会把任务再包一层 {@code OutcomeTrackingRunnable}（为了记执行结果），
 * 所以这里不假设能拿到原始 {@code ScheduledMethodRunnable}：任务标识从包装后的
 * {@code toString()}（形如 {@code com.x.Foo.run}）解析，手动执行直接调 {@link Runnable#run()}——
 * 走的是同一条执行路径，执行结果也会被 Spring 记进任务快照，不用自己维护状态。</p>
 *
 * <p>手动执行同一任务时只允许一个在跑，避免运维连点把日结聚合重复触发。</p>
 */
@Service
public class SchedulerService {

    private static final Logger log = LoggerFactory.getLogger(SchedulerService.class);

    /** 失败原因只留开头一段，避免把整条堆栈塞进接口响应。 */
    private static final int MAX_ERROR_LENGTH = 200;

    private static final String STATUS_NONE = "NONE";

    /** 调度任务的 toString 形如 {@code com.travelagent.Foo.run}。 */
    private static final Pattern TARGET_PATTERN = Pattern.compile("^[\\w.$]+\\.(\\w+)$");

    private final ScheduledTaskSource taskSource;

    /** 正在手动执行的任务，key 为任务标识。 */
    private final ConcurrentMap<String, Boolean> running = new ConcurrentHashMap<>();

    /**
     * 创建服务。
     *
     * @param taskSource 定时任务快照来源
     */
    public SchedulerService(ScheduledTaskSource taskSource) {
        this.taskSource = taskSource;
    }

    /**
     * 列出全部定时任务及其运行状态。
     *
     * @return 按任务标识排序的任务列表
     */
    public List<ScheduledJob> list() {
        List<ScheduledJob> jobs = new ArrayList<>();
        for (Map.Entry<String, ScheduledTask> entry : index().entrySet()) {
            ScheduledTask scheduledTask = entry.getValue();
            Task task = scheduledTask.getTask();
            if (task == null) {
                continue;
            }
            jobs.add(toJob(entry.getKey(), task, scheduledTask.nextExecution()));
        }
        jobs.sort(Comparator.comparing(ScheduledJob::key));
        return jobs;
    }

    /**
     * 手动执行一次指定任务。
     *
     * @param key 任务标识，取自 {@link #list()}
     * @return 执行结果
     */
    public ManualRunResult runNow(String key) {
        if (!StringUtils.hasText(key)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "任务标识不能为空");
        }
        ScheduledTask scheduledTask = index().get(key);
        if (scheduledTask == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "没有这个定时任务：" + key);
        }
        Task task = scheduledTask.getTask();
        if (task == null || task.getRunnable() == null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "这个任务没有可执行内容：" + key);
        }
        if (running.putIfAbsent(key, Boolean.TRUE) != null) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "任务正在执行，稍后再试：" + key);
        }
        long start = System.nanoTime();
        try {
            task.getRunnable().run();
            long tookMillis = (System.nanoTime() - start) / 1_000_000L;
            log.info("手动触发定时任务成功：{}，耗时 {} ms", key, tookMillis);
            return new ManualRunResult(key, true, tookMillis);
        } catch (RuntimeException exception) {
            log.warn("手动触发定时任务失败：{}", key, exception);
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "执行失败：" + truncate(exception.getMessage()));
        } finally {
            running.remove(key);
        }
    }

    /** 给任务编号：同名方法（重载或同简名类）追加序号，保证 key 唯一且稳定。 */
    private Map<String, ScheduledTask> index() {
        Map<String, ScheduledTask> indexed = new HashMap<>();
        Map<String, Integer> counter = new HashMap<>();
        for (ScheduledTask scheduledTask : taskSource.snapshot()) {
            Task task = scheduledTask.getTask();
            if (task == null || task.getRunnable() == null) {
                continue;
            }
            String base = baseKey(task.getRunnable());
            int sequence = counter.merge(base, 1, Integer::sum);
            indexed.put(sequence == 1 ? base : base + "." + sequence, scheduledTask);
        }
        return indexed;
    }

    private String baseKey(Runnable runnable) {
        String text = String.valueOf(runnable);
        Matcher matcher = TARGET_PATTERN.matcher(text);
        if (matcher.matches()) {
            String owner = text.substring(0, text.lastIndexOf('.'));
            return simpleName(owner) + "." + matcher.group(1);
        }
        return simpleName(runnable.getClass().getName());
    }

    /** 简名再去掉外部类前缀，{@code Outer$Inner} / {@code Outer.Inner} 都只留 {@code Inner}，任务清单更好读。 */
    private String simpleName(String className) {
        String simple = ClassUtils.getShortName(className);
        int index = Math.max(simple.lastIndexOf('$'), simple.lastIndexOf('.'));
        return index < 0 ? simple : simple.substring(index + 1);
    }

    private String describeTarget(Runnable runnable) {
        String text = String.valueOf(runnable);
        return TARGET_PATTERN.matcher(text).matches() ? text : runnable.getClass().getName();
    }

    private ScheduledJob toJob(String key, Task task, Instant nextFireTime) {
        TaskExecutionOutcome outcome = task.getLastExecutionOutcome();
        String status = outcome == null ? STATUS_NONE : outcome.status().name();
        Instant lastFireTime = outcome == null ? null : outcome.executionTime();
        Throwable throwable = outcome == null ? null : outcome.throwable();
        return new ScheduledJob(
                key,
                describeTarget(task.getRunnable()),
                describeTrigger(task),
                status,
                lastFireTime,
                throwable == null ? null : truncate(throwable.getMessage()),
                nextFireTime);
    }

    private String describeTrigger(Task task) {
        if (task instanceof CronTask cronTask) {
            return "cron " + cronTask.getExpression();
        }
        if (task instanceof IntervalTask intervalTask) {
            String kind = task instanceof FixedRateTask ? "固定频率" : "上次结束后";
            return "每 " + readable(intervalTask.getIntervalDuration()) + "（" + kind + "）";
        }
        return task.toString();
    }

    private String readable(Duration duration) {
        if (duration == null) {
            return "未知间隔";
        }
        long millis = duration.toMillis();
        if (millis % 1000L == 0) {
            return millis / 1000L + " 秒";
        }
        return millis + " 毫秒";
    }

    private String truncate(String message) {
        if (message == null) {
            return "未知错误";
        }
        if (message.length() <= MAX_ERROR_LENGTH) {
            return message;
        }
        return message.substring(0, MAX_ERROR_LENGTH) + "…";
    }
}
