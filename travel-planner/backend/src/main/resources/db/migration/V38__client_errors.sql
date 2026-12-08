-- 浏览器运行时错误落库。
--
-- 前端 telemetry/errors.ts 早就在报错，但后端没有对应端点，请求全被 404 吞掉：
-- 用户那边白屏或按钮失灵，服务端日志里一条痕迹都没有。这里把错误收下来，
-- 附上当时登录的用户与页面路由，排查「只有某个用户、某个页面才炸」的线上问题时
-- 至少有一个可查的入口。
--
-- 双库兼容：H2(MODE=MySQL) 与 MySQL 8 都支持 AUTO_INCREMENT 与
-- CREATE INDEX（与 V36 同一写法）。

CREATE TABLE client_errors (
    id          BIGINT        NOT NULL AUTO_INCREMENT,
    user_id     BIGINT        NULL,
    kind        VARCHAR(32)   NOT NULL,
    message     VARCHAR(500)  NOT NULL,
    source      VARCHAR(1000) NULL,
    stack       VARCHAR(4000) NULL,
    route       VARCHAR(200)  NULL,
    line_no     INT           NULL,
    column_no   INT           NULL,
    client_time VARCHAR(40)   NULL,
    create_time DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
);

-- 后台排查按时间倒序看，另按用户看「这个人是不是一直报错」。
CREATE INDEX idx_client_errors_time ON client_errors (create_time);
CREATE INDEX idx_client_errors_user ON client_errors (user_id, create_time);