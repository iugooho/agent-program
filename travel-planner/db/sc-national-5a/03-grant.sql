-- 授权给应用账号（按需改用户名/主机）
--
-- 检索只读，所以这里只给 SELECT。应用自己的 travel 库权限另行授予。

GRANT SELECT ON sc_national_5a.* TO 'travel'@'localhost';
GRANT SELECT ON sc_national_5a.* TO 'travel'@'127.0.0.1';
FLUSH PRIVILEGES;
