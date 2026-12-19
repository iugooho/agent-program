package com.travelagent.travelplanner.agent.infrastructure;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import com.travelagent.travelplanner.common.error.BusinessException;
import com.travelagent.travelplanner.common.error.ErrorCode;
import com.travelagent.travelplanner.common.security.OutboundUrlPolicy;
import com.travelagent.travelplanner.config.AgentServiceProperties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 反向拉取 agent-service 的事件流（{@code /internal/runs/{runId}/events}）。
 *
 * <p>为什么用 {@code java.net.http} 而不是 {@code RestClient}：这条连接是长连接，
 * {@code RestClient} 的超时是给"起 run"这类短调用配的，套在事件流上会被读超时掐断。
 * 这里只设连接超时，读没有上限，靠心跳帧判断对端还活着。</p>
 *
 * <p>只交给调用方一个"一帧一帧取"的句柄，不在这里做业务判断：要不要落库、
 * 要不要推给浏览器，是上层 {@link com.travelagent.travelplanner.agent.application.AgentRunEventService} 的事。</p>
 */
@Component
public class AgentEventStreamClient {

    private static final Logger log = LoggerFactory.getLogger(AgentEventStreamClient.class);

    private final AgentServiceProperties properties;

    private final HttpClient httpClient;

    /**
     * 构造客户端。
     *
     * @param properties 连接参数
     * @param allowLoopback 是否允许回环地址（本地 agent-service 在 127.0.0.1）
     */
    public AgentEventStreamClient(
            AgentServiceProperties properties,
            @Value("${app.security.outbound.allow-loopback:false}") boolean allowLoopback) {
        OutboundUrlPolicy.requireSafeHttpUrl(properties.baseUrl(), allowLoopback);
        this.properties = properties;
        this.httpClient = HttpClient.newBuilder()
                // 固定 HTTP/1.1：JDK 默认 HTTP_2 会对明文请求先发一次 h2c 升级探测，
                // uvicorn 不认这种升级，每条 SSE 连接都会打一条 "Unsupported upgrade request" 警告。
                // 长连接用不上多路复用，退一档换来干净的日志。
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(properties.connectTimeoutMs()))
                .build();
    }

    /**
     * 打开一个 run 的事件流，从头（{@code last_seq=0}）开始读。
     *
     * <p>从头读是刻意的：轨迹要完整，重连由缓冲重放解决，不靠事件流断点。</p>
     *
     * @param runId run 标识
     * @return 可逐帧读取的句柄，必须关闭
     */
    public SseSource open(String runId) {
        URI uri = URI.create(trimTrailingSlash(properties.baseUrl())
                + "/internal/runs/" + runId + "/events?last_seq=0");
        HttpRequest request = HttpRequest.newBuilder(uri)
                .header("X-Internal-Token", properties.internalToken())
                .header("Accept", "text/event-stream")
                .GET()
                .build();
        try {
            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() != 200) {
                drain(response.body());
                throw new BusinessException(ErrorCode.AGENT_SERVICE_UNREACHABLE,
                        "事件流不可用，agent-service 返回 " + response.statusCode());
            }
            return new SseSource(response.body());
        } catch (IOException | InterruptedException exc) {
            if (exc instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new BusinessException(ErrorCode.AGENT_SERVICE_UNREACHABLE, "事件流连接失败: " + exc.getMessage());
        }
    }

    /**
     * 去掉 base-url 末尾的斜杠，避免拼出 {@code //internal}。
     *
     * @param baseUrl 配置里的地址
     * @return 规整后的地址
     */
    private String trimTrailingSlash(String baseUrl) {
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    /**
     * 非 200 时把错误体读掉，避免连接资源泄漏；内容只进 debug 日志。
     *
     * @param body 响应体
     */
    private void drain(InputStream body) {
        try (body) {
            String text = new String(body.readAllBytes(), StandardCharsets.UTF_8);
            log.debug("事件流拒绝响应：{}", text);
        } catch (IOException ignored) {
            log.debug("读取事件流错误响应失败", ignored);
        }
    }

    /**
     * 事件流句柄：一次取一个帧，读完就关。
     */
    public static final class SseSource implements AutoCloseable {

        private final InputStream body;

        private final BufferedReader reader;

        SseSource(InputStream body) {
            this.body = body;
            this.reader = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8));
        }

        /**
         * 取下一个帧的 data 载荷。
         *
         * @return 载荷；流结束返回 {@code null}
         * @throws IOException 读取失败
         */
        public String nextData() throws IOException {
            return SseFrameReader.nextData(reader);
        }

        @Override
        public void close() throws IOException {
            try {
                reader.close();
            } finally {
                body.close();
            }
        }
    }
}
