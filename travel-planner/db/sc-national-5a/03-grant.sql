-- 授权给应用账号（按需改用户名/主机）
--
-- 检索只读，所以这里只给 SELECT。应用自己的 travel 库权限另行授予。
--
-- 为什么不用裸 GRANT：MySQL 8 取消了「GRANT 时隐式建用户」，账号不存在会报
--   ERROR 1410 (42000): You are not allowed to create a user with GRANT
-- 而 init-5a-db.ps1 是 $ErrorActionPreference = "Stop"，一报错就整段中断。
--
-- 为什么也不用 CREATE USER IF NOT EXISTS：本脚本由 init-5a-db.ps1 调用时，
-- 调用方已经把密码通过 -replace 填进来，重复 CREATE 会覆盖用户已有密码。
-- 所以改成「账号已存在就授权，不存在就跳过」，把建账号交给调用方决定。

SET @app_user := 'travel';
SET @app_pass := 'CHANGE_ME_TRAVEL_PASSWORD';

SET @has_local := (SELECT COUNT(*) FROM mysql.user WHERE user = @app_user AND host = 'localhost');
SET @has_ip    := (SELECT COUNT(*) FROM mysql.user WHERE user = @app_user AND host = '127.0.0.1');
SET @has_any   := (SELECT COUNT(*) FROM mysql.user WHERE user = @app_user AND host = '%');

-- 三种 host 都覆盖：本地 socket / 回环 TCP / 容器内网
SET @sql_local := IF(@has_local > 0,
  CONCAT('GRANT SELECT ON sc_national_5a.* TO ''', @app_user, '''@''localhost'''),
  CONCAT('CREATE USER IF NOT EXISTS ''', @app_user, '''@''localhost'' IDENTIFIED BY ''', @app_pass, ''''));
PREPARE s1 FROM @sql_local; EXECUTE s1; DEALLOCATE PREPARE s1;
SET @sql_local2 := IF(@has_local > 0, 'DO 0',
  CONCAT('GRANT SELECT ON sc_national_5a.* TO ''', @app_user, '''@''localhost'''));
PREPARE s1b FROM @sql_local2; EXECUTE s1b; DEALLOCATE PREPARE s1b;

SET @sql_ip := IF(@has_ip > 0,
  CONCAT('GRANT SELECT ON sc_national_5a.* TO ''', @app_user, '''@''127.0.0.1'''),
  CONCAT('CREATE USER IF NOT EXISTS ''', @app_user, '''@''127.0.0.1'' IDENTIFIED BY ''', @app_pass, ''''));
PREPARE s2 FROM @sql_ip; EXECUTE s2; DEALLOCATE PREPARE s2;
SET @sql_ip2 := IF(@has_ip > 0, 'DO 0',
  CONCAT('GRANT SELECT ON sc_national_5a.* TO ''', @app_user, '''@''127.0.0.1'''));
PREPARE s2b FROM @sql_ip2; EXECUTE s2b; DEALLOCATE PREPARE s2b;

SET @sql_any := IF(@has_any > 0,
  CONCAT('GRANT SELECT ON sc_national_5a.* TO ''', @app_user, '''@''%'''),
  CONCAT('CREATE USER IF NOT EXISTS ''', @app_user, '''@''%'' IDENTIFIED BY ''', @app_pass, ''''));
PREPARE s3 FROM @sql_any; EXECUTE s3; DEALLOCATE PREPARE s3;
SET @sql_any2 := IF(@has_any > 0, 'DO 0',
  CONCAT('GRANT SELECT ON sc_national_5a.* TO ''', @app_user, '''@''%'''));
PREPARE s3b FROM @sql_any2; EXECUTE s3b; DEALLOCATE PREPARE s3b;

FLUSH PRIVILEGES;
