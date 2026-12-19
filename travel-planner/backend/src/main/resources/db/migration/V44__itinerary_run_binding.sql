-- run 与落库行程的绑定，以及 agent 原始成稿快照。
--
-- 背景：成稿的权威来源是 agent 进程内的 run 台账，服务一重启就没了。Java 侧在 run 收尾时
-- 主动拉一次成稿落库，这样"生成完就有历史"，不再依赖 agent 是否还活着。
--
-- 两张表各自的职责：
--   itinerary_runs          一次 run 只落一版，run_id 主键做幂等
--   itinerary_agent_payload 存 agent 原文（snake_case），给规划页历史恢复渲染用；
--                           itineraries.itinerary_json 存的是 Java 域模型的 camelCase 结构，
--                           两套结构的字段名与嵌套都不兼容，各存一份比来回转换更可靠。

CREATE TABLE itinerary_runs (
    run_id          VARCHAR(64)  NOT NULL,
    itinerary_id    BIGINT       NOT NULL,
    trip_request_id BIGINT       NOT NULL,
    create_time     TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (run_id)
);

CREATE INDEX idx_itinerary_runs_itinerary ON itinerary_runs (itinerary_id);

CREATE TABLE itinerary_agent_payload (
    itinerary_id BIGINT       NOT NULL,
    run_id       VARCHAR(64)  NOT NULL,
    payload_json LONGTEXT     NOT NULL,
    create_time  TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (itinerary_id)
);
