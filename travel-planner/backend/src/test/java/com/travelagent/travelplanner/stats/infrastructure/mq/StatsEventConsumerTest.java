package com.travelagent.travelplanner.stats.infrastructure.mq;

import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.stats.domain.StatsModels;
import com.travelagent.travelplanner.stats.domain.StatsRepository;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;

/** Rabbit 批量监听容器传给方法的 payload 形态回归测试。 */
class StatsEventConsumerTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void acceptsConvertedStringsRawMessagesAndBytes() throws Exception {
        StatsRepository repository = mock(StatsRepository.class);
        StatsEventConsumer consumer = new StatsEventConsumer(repository, objectMapper);
        StatsModels.Event event = new StatsModels.Event("evt-converted", "LOGIN", 7L, 120,
                true, false, "CITY");
        String json = objectMapper.writeValueAsString(event);
        Message raw = new Message(json.getBytes(StandardCharsets.UTF_8), new MessageProperties());

        consumer.onEvents(List.of(json, raw, json.getBytes(StandardCharsets.UTF_8), 42));

        verify(repository).insertEvents(argThat(batch -> batch.size() == 3
                && batch.stream().allMatch(item -> "evt-converted".equals(item.eventId()))));
        org.assertj.core.api.Assertions.assertThat(consumer.consumedCount()).isEqualTo(3);
        org.assertj.core.api.Assertions.assertThat(consumer.droppedCount()).isEqualTo(1);
    }
}
