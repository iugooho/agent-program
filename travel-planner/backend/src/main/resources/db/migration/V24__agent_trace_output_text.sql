-- 轨迹表补输出正文：调试台要能"回放"这一次 Agent 到底产出了什么，
-- 只有 output_digest（16 位指纹）看不出内容，只能比对两次是否一致。
-- 归属：C（智能体）。V17 建表时漏了正文列，V21 补上。
-- 写法与既有迁移一致：只用 MySQL 8 与 H2(MODE=MySQL) 都支持的语法。

ALTER TABLE agent_traces ADD COLUMN output_text VARCHAR(1000) NULL;
