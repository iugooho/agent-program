package com.travelagent.travelplanner.tool.application;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.travelagent.travelplanner.common.request.RequestContext;
import com.travelagent.travelplanner.domain.tool.ToolDegradeReason;
import com.travelagent.travelplanner.domain.tool.ToolProvenance;
import com.travelagent.travelplanner.domain.tool.ToolResult;
import com.travelagent.travelplanner.domain.tool.TravelTool;
import com.travelagent.travelplanner.domain.tool.dto.AttractionSearchRequest;
import com.travelagent.travelplanner.runtime.application.RuntimeEventService;
import com.travelagent.travelplanner.tool.infrastructure.persistence.ToolCallMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * 验证工具调用日志的格式、级别与 requestId 关联。
 *
 * <p>分工表里 D 负责「外部工具调用记录」一行，除了落库（tool_calls / source_evidences），
 * 还要按 A 的日志底座规范打一行结构化日志，才能凭 requestId 从日志文件反查到具体调用。
 * 这里用 logback 的 ListAppender 抓日志行做断言，不依赖外部系统。</p>
 */
class ToolInvocationLogTest {

    private ListAppender<ILoggingEvent> appender;
    private Logger serviceLogger;
    private ToolCallMapper mapper;

    @BeforeEach
    void setUp() {
        serviceLogger = (Logger) LoggerFactory.getLogger(ToolInvocationService.class);
        appender = new ListAppender<>();
        appender.start();
        serviceLogger.addAppender(appender);
        serviceLogger.setLevel(Level.INFO);

        mapper = mock(ToolCallMapper.class);
        // 模拟自增主键回填，否则日志行里 rowId 是 -
        doAnswer(invocation -> {
            Map<String, Object> params = invocation.getArgument(0);
            params.put("id", 43L);
            return 1;
        }).when(mapper).insertCall(ArgumentMatchers.anyMap());
    }

    @AfterEach
    void tearDown() {
        serviceLogger.detachAppender(appender);
    }

    @Test
    @DisplayName("成功的工具调用打 INFO，且字段齐全")
    void successLogsAtInfo() {
        ToolInvocationService service = service(okResult());

        ILoggingEvent event = runOnce(service);

        assertThat(event.getLevel()).isEqualTo(Level.INFO);
        String line = event.getFormattedMessage();
        assertThat(line).startsWith("event=tool.call");
        assertThat(line).contains("tool=search_attractions");
        assertThat(line).contains("status=SUCCESS");
        assertThat(line).contains("degraded=false");
        assertThat(line).contains("userRef=7");
        assertThat(line).contains("rowId=43");
        assertThat(line).containsPattern("costMs=\\d+");
        assertThat(line).containsPattern("argsChars=\\d+");
        assertThat(line).containsPattern("argsDigest=[0-9a-f]{16}");
    }

    @Test
    @DisplayName("降级调用打 WARN")
    void degradedLogsAtWarn() {
        ToolInvocationService service = service(degradedResult());

        ILoggingEvent event = runOnce(service);

        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getFormattedMessage()).contains("degraded=true");
    }

    @Test
    @DisplayName("requestId 从 MDC 取到并写进日志行与数据库参数")
    void carriesRequestId() {
        ToolInvocationService service = service(okResult());

        RequestContext.runWith("req-abc-123456", () -> runOnce(service));

        verify(mapper).insertCall(ArgumentMatchers.argThat((Map<String, Object> params) ->
                "req-abc-123456".equals(params.get("requestId"))));
        assertThat(messages()).anyMatch(line -> line.contains("requestId=req-abc-123456"));
    }

    @Test
    @DisplayName("没有请求上下文时 requestId 写 -")
    void missingRequestIdFallsBackToDash() {
        ToolInvocationService service = service(okResult());

        runOnce(service);

        assertThat(messages()).anyMatch(line -> line.contains("requestId=-"));
    }

    @Test
    @DisplayName("入参正文不进日志，只留长度与 sha256 前 16 位")
    void argsAreNotLoggedInPlainText() {
        ToolInvocationService service = service(okResult());
        AttractionSearchRequest request = new AttractionSearchRequest("杭州", null, null, null, 20);

        ILoggingEvent event = runOnce(service, request);

        String line = event.getFormattedMessage();
        assertThat(line).doesNotContain("杭州");
        assertThat(line).containsPattern("argsDigest=[0-9a-f]{16}");
        assertThat(line).contains("argsChars=" + serialize(request).length());
    }

    @Test
    @DisplayName("logger 级别调到 WARN 时，降级调用的日志仍然打得出来")
    void degradedStillLogsWhenLevelIsWarn() {
        // 曾经的实现开头有 if (!log.isInfoEnabled()) return;，把级别调到 WARN 后
        // 连本该打 WARN 的降级调用也一起被吞掉。这条用例锁住这个回归。
        serviceLogger.setLevel(Level.WARN);
        ToolInvocationService service = service(degradedResult());

        ILoggingEvent event = runOnce(service);

        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getFormattedMessage()).contains("degraded=true");
    }

    @Test
    @DisplayName("logger 级别调到 ERROR 时，成功调用不再产生日志行")
    void successIsSilentWhenLevelIsError() {
        serviceLogger.setLevel(Level.ERROR);
        ToolInvocationService service = service(okResult());

        appender.list.clear();
        service.invoke(ToolInvocationContext.ofUser(7L, "search_attractions"),
                new AttractionSearchRequest("杭州", null, null, null, 20));

        assertThat(appender.list).isEmpty();
    }

    // ------------------------------------------------------------------ 辅助

    private ToolInvocationService service(ToolResult<?> result) {
        ToolRegistry registry = new ToolRegistry(List.of(new StubTool(result)));
        ToolExecutionGuard guard = new ToolExecutionGuard();
        RuntimeEventService runtimeEventService = mock(RuntimeEventService.class);
        return new ToolInvocationService(registry, guard, mapper, runtimeEventService);
    }

    private ILoggingEvent runOnce(ToolInvocationService service) {
        return runOnce(service, new AttractionSearchRequest("杭州", null, null, null, 20));
    }

    private ILoggingEvent runOnce(ToolInvocationService service, Object request) {
        appender.list.clear();
        service.invoke(ToolInvocationContext.ofUser(7L, "search_attractions"), request);
        assertThat(appender.list).isNotEmpty();
        return appender.list.get(appender.list.size() - 1);
    }

    private List<String> messages() {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    /** 与 ToolInvocationService 里 serialize 等价的 JSON 序列化，用于核对 argsChars。 */
    private static String serialize(Object value) {
        return ApiJson.write(value);
    }

    private static ToolResult<String> okResult() {
        return ToolResult.ok(
                "ok",
                ToolProvenance.fresh("全国5A级景区库", Instant.now(), Instant.now().plusSeconds(3600)));
    }

    private static ToolResult<String> degradedResult() {
        return ToolResult.degraded(
                null,
                ToolProvenance.degraded("tools:search_attractions", ToolDegradeReason.SOURCE_ERROR, Instant.now()),
                List.of("数据源不可用"));
    }

    /** 固定返回指定结果的桩工具。 */
    private static final class StubTool implements TravelTool<AttractionSearchRequest, String> {

        private final ToolResult<?> result;

        private StubTool(ToolResult<?> result) {
            this.result = result;
        }

        @Override
        public String name() {
            return "search_attractions";
        }

        @Override
        @SuppressWarnings("unchecked")
        public ToolResult<String> execute(AttractionSearchRequest request) {
            return (ToolResult<String>) result;
        }
    }
}
