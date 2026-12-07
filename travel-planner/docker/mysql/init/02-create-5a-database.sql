-- 全国 5A 级景区库（sc_national_5a）
--
-- 由 travel-planner/db/sc-national-5a/ 下的脚本建立，见该目录 README。
-- 放在 docker/mysql/init/ 里是为了让容器首次初始化时自动就绪；
-- 已经初始化过的数据目录不会再执行，需要手动跑一遍那三个脚本。

CREATE DATABASE IF NOT EXISTS sc_national_5a
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

GRANT SELECT ON sc_national_5a.* TO 'travel'@'%';
FLUSH PRIVILEGES;
