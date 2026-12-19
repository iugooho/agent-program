package com.travelagent.streaming;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.Serializable;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.HashSet;
import java.util.Properties;
import java.util.Set;
import org.apache.flink.api.common.restartstrategy.RestartStrategies;
import org.apache.flink.api.java.utils.ParameterTool;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.sink.RichSinkFunction;
import org.apache.flink.streaming.api.functions.source.RichSourceFunction;
import org.apache.flink.streaming.api.functions.windowing.ProcessWindowFunction;
import org.apache.flink.streaming.api.windowing.assigners.TumblingProcessingTimeWindows;
import org.apache.flink.streaming.api.windowing.windows.TimeWindow;
import org.apache.flink.util.Collector;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;

/**
 * TripStar 实时统计作业：Kafka 埋点事件 -> Flink 10 秒滚动窗口 -> MySQL stats_stream_window。
 *
 * <p>RabbitMQ 链路负责逐个埋点异步写 stats_event；本作业独立计算每个事件类型在窗口内的
 * 总量、成功/降级数、去重用户数、平均耗时，供课程演示实时流处理与 MySQL 流指标查询。</p>
 */
public final class StatsStreamingJob {

    private StatsStreamingJob() {
    }

    /**
     * 作业入口。
     *
     * @param args Kafka、窗口与 MySQL 参数
     * @throws Exception 作业提交或执行失败
     */
    public static void main(String[] args) throws Exception {
        ParameterTool params = ParameterTool.fromArgs(args);
        String bootstrap = params.get("bootstrap", "kafka:9092");
        String topic = params.get("topic", "travel-stats-events");
        String group = params.get("group", "travel-stats-flink");
        long windowSeconds = params.getLong("window-seconds", 10L);
        String mysqlUrl = params.get("mysql-url", System.getenv("MYSQL_URL"));
        String mysqlUser = params.get("mysql-user", System.getenv("MYSQL_USER"));
        String mysqlPassword = params.get("mysql-password", System.getenv("MYSQL_PASSWORD"));
        if (mysqlUrl == null || mysqlUser == null || mysqlPassword == null) {
            throw new IllegalArgumentException("需要 MYSQL_URL、MYSQL_USER、MYSQL_PASSWORD 或同名作业参数");
        }

        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        env.setRestartStrategy(RestartStrategies.fixedDelayRestart(3, 5000L));
        env.getConfig().setGlobalJobParameters(params);

        DataStream<String> source = env.addSource(new KafkaStatsSource(bootstrap, topic, group))
                .name("kafka-stats-events").uid("stats-kafka-source");
        DataStream<StatsEvent> events = source.flatMap(new EventParser())
                .name("parse-stats-event").uid("stats-parse");
        DataStream<StreamAggregate> aggregates = events
                .keyBy(event -> event.eventType)
                .window(TumblingProcessingTimeWindows.of(Duration.ofSeconds(windowSeconds)))
                .process(new WindowAggregator())
                .name("window-stats-aggregate").uid("stats-window-aggregate");
        aggregates.addSink(new MysqlAggregateSink(mysqlUrl, mysqlUser, mysqlPassword))
                .name("mysql-stats-stream-window").uid("stats-mysql-sink");
        env.execute("TripStar Kafka to MySQL stream statistics");
    }

    /** Kafka 事件输入。 */
    public static class KafkaStatsSource extends RichSourceFunction<String> {
        private static final long serialVersionUID = 1L;
        private final String bootstrap;
        private final String topic;
        private final String group;
        private transient volatile boolean running;
        private transient volatile KafkaConsumer<String, String> consumer;

        public KafkaStatsSource(String bootstrap, String topic, String group) {
            this.bootstrap = bootstrap;
            this.topic = topic;
            this.group = group;
        }

        @Override
        public void open(Configuration parameters) {
            // transient 字段不参与序列化，必须在 TaskManager 的 open 阶段显式恢复运行标志。
            running = true;
            Properties props = new Properties();
            props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
            props.put(ConsumerConfig.GROUP_ID_CONFIG, group);
            props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
            props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
            props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "latest");
            props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "true");
            consumer = new KafkaConsumer<>(props);
            consumer.subscribe(java.util.List.of(topic));
        }

        @Override
        public void run(SourceContext<String> context) {
            while (running) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(500));
                for (ConsumerRecord<String, String> record : records) {
                    synchronized (context.getCheckpointLock()) {
                        context.collect(record.value());
                    }
                }
            }
        }

        @Override
        public void cancel() {
            running = false;
            KafkaConsumer<String, String> current = consumer;
            if (current != null) {
                current.wakeup();
            }
        }

        @Override
        public void close() {
            KafkaConsumer<String, String> current = consumer;
            consumer = null;
            if (current != null) {
                current.close();
            }
        }
    }

    /** 解析后的最小事件模型。 */
    public static class StatsEvent implements Serializable {
        private static final long serialVersionUID = 1L;
        public String eventType;
        public Long userId;
        public Integer durationMs;
        public boolean success;
        public boolean degraded;
    }

    /** JSON 埋点 -> 强类型事件；坏消息跳过，不拖垮整个窗口。 */
    public static class EventParser extends org.apache.flink.api.common.functions.RichFlatMapFunction<String, StatsEvent> {
        private static final long serialVersionUID = 1L;
        private transient ObjectMapper mapper;

        @Override
        public void open(Configuration parameters) {
            mapper = new ObjectMapper();
        }

        @Override
        public void flatMap(String value, Collector<StatsEvent> out) {
            try {
                JsonNode node = mapper.readTree(value);
                JsonNode type = node.get("eventType");
                if (type == null || type.isNull() || type.asText().isBlank()) {
                    return;
                }
                StatsEvent event = new StatsEvent();
                event.eventType = type.asText();
                event.userId = node.path("userId").isNumber() ? node.get("userId").asLong() : null;
                event.durationMs = node.path("durationMs").isNumber() ? node.get("durationMs").asInt() : null;
                event.success = node.path("success").asBoolean(false);
                event.degraded = node.path("degraded").asBoolean(false);
                out.collect(event);
            } catch (Exception ignored) {
                // 单条畸形埋点不进入统计，消费者继续处理后续事件。
            }
        }
    }

    /** Flink 窗口聚合结果，也是 MySQL sink 的输入。 */
    public static class StreamAggregate implements Serializable {
        private static final long serialVersionUID = 1L;
        public String eventType;
        public long windowStart;
        public long windowEnd;
        public long totalCount;
        public long successCount;
        public long degradedCount;
        public long distinctUsers;
        public Double avgDurationMs;
    }

    /** 按事件类型统计每个滚动窗口。 */
    public static class WindowAggregator
            extends ProcessWindowFunction<StatsEvent, StreamAggregate, String, TimeWindow> {
        private static final long serialVersionUID = 1L;

        @Override
        public void process(String key, Context context, Iterable<StatsEvent> elements,
                            Collector<StreamAggregate> out) {
            Set<Long> users = new HashSet<>();
            long total = 0;
            long success = 0;
            long degraded = 0;
            long durationCount = 0;
            long durationSum = 0;
            for (StatsEvent event : elements) {
                total++;
                if (event.success) {
                    success++;
                }
                if (event.degraded) {
                    degraded++;
                }
                if (event.userId != null) {
                    users.add(event.userId);
                }
                if (event.durationMs != null) {
                    durationCount++;
                    durationSum += event.durationMs;
                }
            }
            StreamAggregate result = new StreamAggregate();
            result.eventType = key;
            result.windowStart = context.window().getStart();
            result.windowEnd = context.window().getEnd();
            result.totalCount = total;
            result.successCount = success;
            result.degradedCount = degraded;
            result.distinctUsers = users.size();
            result.avgDurationMs = durationCount == 0 ? null : (double) durationSum / durationCount;
            out.collect(result);
        }
    }

    /** 将窗口结果幂等 upsert 到 MySQL。 */
    public static class MysqlAggregateSink extends RichSinkFunction<StreamAggregate> {
        private static final long serialVersionUID = 1L;
        private final String url;
        private final String user;
        private final String password;
        private transient Connection connection;
        private transient PreparedStatement statement;

        public MysqlAggregateSink(String url, String user, String password) {
            this.url = url;
            this.user = user;
            this.password = password;
        }

        @Override
        public void open(Configuration parameters) throws Exception {
            Class.forName("com.mysql.cj.jdbc.Driver");
            connection = DriverManager.getConnection(url, user, password);
            statement = connection.prepareStatement("""
                    INSERT INTO stats_stream_window
                      (window_start, window_end, event_type, total_count, success_count,
                       degraded_count, distinct_users, avg_duration_ms)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?) AS incoming
                    ON DUPLICATE KEY UPDATE total_count = incoming.total_count,
                      success_count = incoming.success_count, degraded_count = incoming.degraded_count,
                      distinct_users = incoming.distinct_users, avg_duration_ms = incoming.avg_duration_ms,
                      updated_at = CURRENT_TIMESTAMP(6)
                    """);
        }

        @Override
        public void invoke(StreamAggregate value, Context context) throws Exception {
            try {
                statement.setLong(1, value.windowStart);
                statement.setLong(2, value.windowEnd);
                statement.setString(3, value.eventType);
                statement.setLong(4, value.totalCount);
                statement.setLong(5, value.successCount);
                statement.setLong(6, value.degradedCount);
                statement.setLong(7, value.distinctUsers);
                if (value.avgDurationMs == null) {
                    statement.setNull(8, java.sql.Types.DOUBLE);
                } else {
                    statement.setDouble(8, value.avgDurationMs);
                }
                statement.executeUpdate();
            } catch (SQLException exception) {
                connection = null;
                throw exception;
            }
        }

        @Override
        public void close() throws Exception {
            if (statement != null) {
                statement.close();
            }
            if (connection != null) {
                connection.close();
            }
        }
    }
}
