-- MySQL 容器首次初始化时执行（只有数据目录为空才会跑）。
-- travel：Java 业务库 + 知识图谱（Flyway V40 会把 kg_* 表和种子数据装入 travel）。
-- tripstar_agent：Python 智能体的行程、咨询、线路、运行台账与用户记忆。
-- sc_national_5a：景点检索库，由 02-create-5a-database.sql 创建并灌入 377 条 5A 数据。
-- 所有组件共用同一个 MySQL 8 实例，不再使用 H2、SQLite、PostgreSQL 或 Elasticsearch。

CREATE DATABASE IF NOT EXISTS travel
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

CREATE DATABASE IF NOT EXISTS tripstar_agent
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

-- 应用账号对各业务 schema 授权（本地演示口径；上线请按库最小授权）
GRANT ALL PRIVILEGES ON travel.*          TO 'travel'@'%';
GRANT ALL PRIVILEGES ON tripstar_agent.*  TO 'travel'@'%';
FLUSH PRIVILEGES;
