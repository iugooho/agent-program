package com.travelagent.travelplanner.agent.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SSE 帧读取的边界：多行 data、注释心跳、连续空行、流突然结束。
 *
 * <p>这几条都是真实联调里踩过的形状：中间件会把长 JSON 折行、Python 每隔一段时间发
 * {@code : keepalive}、断开时最后一帧可能没有结尾空行。</p>
 */
class SseFrameReaderTest {

    @Test
    @DisplayName("一次取出一个 data 载荷，忽略 id 行")
    void readsSingleFrame() throws IOException {
        BufferedReader reader = reader("id: 1\ndata: {\"type\":\"step.start\"}\n\n");

        assertThat(SseFrameReader.nextData(reader)).isEqualTo("{\"type\":\"step.start\"}");
        assertThat(SseFrameReader.nextData(reader)).isNull();
    }

    @Test
    @DisplayName("多行 data 按换行拼回一个 JSON")
    void joinsMultiLineData() throws IOException {
        BufferedReader reader = reader("data: {\"type\":\"agent.result\",\ndata: \"agent\":\"risk\"}\n\n");

        assertThat(SseFrameReader.nextData(reader)).isEqualTo("{\"type\":\"agent.result\",\n\"agent\":\"risk\"}");
    }

    @Test
    @DisplayName("心跳注释被丢弃，不会当成载荷")
    void skipsComments() throws IOException {
        BufferedReader reader = reader(": keepalive\n\ndata: {\"seq\":2}\n\n");

        assertThat(SseFrameReader.nextData(reader)).isEqualTo("{\"seq\":2}");
    }

    @Test
    @DisplayName("流末尾没有空行也能交出最后一帧")
    void flushesTrailingFrame() throws IOException {
        BufferedReader reader = reader("data: {\"seq\":3}");

        assertThat(SseFrameReader.nextData(reader)).isEqualTo("{\"seq\":3}");
        assertThat(SseFrameReader.nextData(reader)).isNull();
    }

    @Test
    @DisplayName("只去掉冒号后的一个空格，保留 JSON 自身格式")
    void keepsInnerSpacing() throws IOException {
        BufferedReader reader = reader("data:  {\"a\": 1}\n\n");

        assertThat(SseFrameReader.nextData(reader)).isEqualTo(" {\"a\": 1}");
    }

    private BufferedReader reader(String raw) {
        return new BufferedReader(new StringReader(raw));
    }
}
