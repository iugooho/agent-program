-- MySQL 容器首次初始化时执行（只有数据目录为空才会跑）。
-- MYSQL_DATABASE 已经建好 travel 库；这里补第二个业务库并授权给应用账号。
--
-- travel     ：TripStar 那套用的库
-- travel_tp  ：TripPlanner（hbtest）这套用的库
--
-- 两套应用共用同一个 MySQL 实例、各自一个 schema，互不影响。

CREATE DATABASE IF NOT EXISTS travel
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

CREATE DATABASE IF NOT EXISTS travel_tp
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

-- 应用账号对两个库都有全量权限（本地演示口径；上线请按库最小授权）
GRANT ALL PRIVILEGES ON travel.*    TO 'travel'@'%';
GRANT ALL PRIVILEGES ON travel_tp.* TO 'travel'@'%';
FLUSH PRIVILEGES;
