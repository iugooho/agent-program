-- 敏感字段加密：users.email / users.phone 以密文（enc:v1:...）存储，
-- email_hash 保存邮箱的 HMAC-SHA256 查找指纹，等值查询走该列，库中不再依赖明文邮箱。
-- 历史明文行保持可读（读取时无 enc:v1: 前缀原样返回），登录查询同时匹配 email 与 email_hash。
ALTER TABLE users ADD COLUMN email_hash VARCHAR(64);

-- email 加密后最长约 383 字符（254 字符明文 + 前缀 + IV/tag 的 Base64），原 VARCHAR(254) 放不下。
ALTER TABLE users MODIFY COLUMN email VARCHAR(400) NOT NULL;

-- 密文每次随机 IV，uk_users_email 无法再阻止重复邮箱，唯一性改由 email_hash 保证（明文行该列为 NULL，不参与冲突）。
CREATE UNIQUE INDEX uk_users_email_hash ON users (email_hash);
