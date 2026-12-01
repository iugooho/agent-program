-- 轨迹表区分"谁做的"：agent 级和工具级混在一张表里，
-- 调试台要能一眼看出"这 20 毫秒是模型节点还是高德查询"。
-- 归属：C（智能体）。V17 建表、V24 补正文，这里补类型列。
-- 写法与既有迁移一致：只用 MySQL 8 与 H2(MODE=MySQL) 都支持的语法。

ALTER TABLE agent_traces ADD COLUMN kind VARCHAR(16) NOT NULL DEFAULT 'agent';
