-- 字段加密后 users.phone 存储 enc:v1:<base64(iv||ct||tag)> 约 59 字符，原 VARCHAR(20) 放不下，
-- 加宽到 128 以容纳密文（email 列已在 V40 加宽到 VARCHAR(400) 并配套 email_hash 唯一索引）。
ALTER TABLE users MODIFY COLUMN phone VARCHAR(128);
