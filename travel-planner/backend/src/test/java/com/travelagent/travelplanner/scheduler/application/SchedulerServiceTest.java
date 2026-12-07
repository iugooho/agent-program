package com.travelagent.travelplanner.scheduler.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.scheduler.domain.ManualRunResult;
import com.travelagent.travelplanner.scheduler.domain.ScheduledJob;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.Task;
import org.springframework.scheduling.config.TaskExecutionOutcome;
import org.springframework.scheduling.support.ScheduledMethodRunnable;

/** 定时任务治理单元测试：快照映射、手动补跑、并发互斥。 */
class SchedulerServiceTest {

    private ScheduledTaskSource taskSource;
    private SchedulerService service;

    @BeforeEach
    void setUp() {
        taskSource = mock(ScheduledTaskSource.class);
        service = new SchedulerService(taskSource);
    }

    /** 被调度的目标对象，用真实实例才能验证手动执行确实打到了方法上。 */
    static class SampleTask {

        private final AtomicInteger runs = new AtomicInteger();
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        public void run() {
            runs.incrementAndGet();
        }

        public void failing() {
            throw new IllegalStateException("数据库连接超时");
        }

        public void blocking() {
            entered.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private ScheduledTask cronTaskOf(SampleTask sample, String methodName, String expression) throws Exception {
        ScheduledMethodRunnable runnable = new ScheduledMethodRunnable(sample, SampleTask.class.getMethod(methodName));
        ScheduledTask scheduledTask = mock(ScheduledTask.class);
        when(scheduledTask.getTask()).thenReturn(new CronTask(runnable, expression));
        when(scheduledTask.nextExecution()).thenReturn(Instant.parse("2026-12-01T02:05:00Z"));
        return scheduledTask;
    }

    private void givenTasks(ScheduledTask... tasks) {
        Set<ScheduledTask> set = new LinkedHashSet<>(List.of(tasks));
        when(taskSource.snapshot()).thenReturn(set);
    }

    @Test
    @DisplayName("任务快照：标识、cron 描述、下次执行时间都来自容器真实注册")
    void listMapsRegisteredTask() throws Exception {
        givenTasks(cronTaskOf(new SampleTask(), "run", "0 */5 * * * *"));

        List<ScheduledJob> jobs = service.list();

        assertEquals(1, jobs.size());
        ScheduledJob job = jobs.get(0);
        assertEquals("SampleTask.run", job.key());
        assertEquals("cron 0 */5 * * * *", job.trigger());
        assertEquals("NONE", job.lastStatus());
        assertNotNull(job.nextFireTime());
        assertTrue(job.target().endsWith(".run"));
    }

    @Test
    @DisplayName("任务快照：上次执行失败要带出错误信息")
    void listReportsLastFailure() {
        Runnable runnable = mock(Runnable.class);
        when(runnable.toString()).thenReturn("com.travelagent.demo.HistoryJob.rebuild");
        Task failedTask = mock(Task.class);
        when(failedTask.getRunnable()).thenReturn(runnable);
        when(failedTask.getLastExecutionOutcome()).thenReturn(new TaskExecutionOutcome(
                Instant.parse("2026-12-01T00:05:00Z"),
                TaskExecutionOutcome.Status.ERROR,
                new IllegalStateException("数据库连接超时")));
        ScheduledTask scheduledTask = mock(ScheduledTask.class);
        when(scheduledTask.getTask()).thenReturn(failedTask);
        when(scheduledTask.nextExecution()).thenReturn(Instant.parse("2026-12-01T00:10:00Z"));
        givenTasks(scheduledTask);

        ScheduledJob job = service.list().get(0);

        assertEquals("HistoryJob.rebuild", job.key());
        assertEquals("ERROR", job.lastStatus());
        assertEquals("数据库连接超时", job.lastError());
        assertEquals(Instant.parse("2026-12-01T00:05:00Z"), job.lastFireTime());
    }

    @Test
    @DisplayName("同名任务按顺序编号，key 不互相覆盖")
    void listNumbersDuplicateKeys() throws Exception {
        givenTasks(cronTaskOf(new SampleTask(), "run", "0 */5 * * * *"),
                cronTaskOf(new SampleTask(), "run", "0 */5 * * * *"));

        List<String> keys = service.list().stream().map(ScheduledJob::key).toList();

        assertEquals(List.of("SampleTask.run", "SampleTask.run.2"), keys);
    }

    @Test
    @DisplayName("手动补跑：真的执行一次目标方法")
    void runNowInvokesTarget() throws Exception {
        SampleTask sample = new SampleTask();
        givenTasks(cronTaskOf(sample, "run", "0 5 0 * * *"));

        ManualRunResult result = service.runNow("SampleTask.run");

        assertTrue(result.success());
        assertEquals(1, sample.runs.get());
    }

    @Test
    @DisplayName("手动补跑：任务抛异常时转成可读的业务错误，不把堆栈扔给前端")
    void runNowWrapsFailure() throws Exception {
        givenTasks(cronTaskOf(new SampleTask(), "failing", "0 0 1 * * *"));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.runNow("SampleTask.failing"));

        assertEquals(ErrorCode.INTERNAL_ERROR, exception.errorCode());
        assertTrue(exception.getMessage().contains("数据库连接超时"));
    }

    @Test
    @DisplayName("手动补跑：任务不存在返回资源不存在")
    void runNowRejectsUnknownKey() {
        givenTasks();

        BusinessException exception = assertThrows(BusinessException.class, () -> service.runNow("Nope.run"));

        assertEquals(ErrorCode.RESOURCE_NOT_FOUND, exception.errorCode());
    }

    @Test
    @DisplayName("手动补跑：空标识直接拒绝")
    void runNowRejectsBlankKey() {
        BusinessException exception = assertThrows(BusinessException.class, () -> service.runNow("  "));

        assertEquals(ErrorCode.PARAM_INVALID, exception.errorCode());
    }

    @Test
    @DisplayName("手动补跑：同一任务并发只放过一个，避免连点跑两遍")
    void runNowRejectsConcurrentRun() throws Exception {
        SampleTask sample = new SampleTask();
        givenTasks(cronTaskOf(sample, "blocking", "0 0 2 * * *"));

        Thread first = new Thread(() -> service.runNow("SampleTask.blocking"));
        first.start();
        assertTrue(sample.entered.await(2, TimeUnit.SECONDS));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.runNow("SampleTask.blocking"));
        assertEquals(ErrorCode.PARAM_INVALID, exception.errorCode());

        sample.release.countDown();
        first.join(TimeUnit.SECONDS.toMillis(3));
    }
}
