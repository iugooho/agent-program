-- 请求 ID 留痕：把网关、应用日志与授权变更审计串成同一条链路。
ALTER TABLE sys_auth_audit_log
    ADD COLUMN request_id VARCHAR(128) NULL;

CREATE INDEX idx_auth_audit_request_id ON sys_auth_audit_log (request_id);
