# 请求保护

## 请求 ID

所有 HTTP 请求都会获得 `X-Request-Id`。合法传入值原样保留，否则由后端生成 UUID。
该值同时写入：

- 响应头 `X-Request-Id`
- Logback MDC，日志格式字段为 `requestId`
- RBAC 授权审计表的 `request_id`

Nginx 使用 `$request_id` 生成并向后端透传，避免网关和应用各生成一套编号。

## 幂等

在创建行程、导出、下单等写接口的 Controller 方法上添加 `@Idempotent`：

```java
@Idempotent
@PostMapping
ApiResponse<CreateTripResponse> create(...) {
    // ...
}
```

客户端提交 `Idempotency-Key`，格式为 8 到 128 位：

```text
[A-Za-z0-9._:-]+
```

同一用户、HTTP 方法、URI 和幂等键在 TTL 内只执行一次。重复请求返回第一次的状态码与响应体，
并带响应头 `Idempotency-Replayed: true`。首次请求处理中时返回错误码 `1014`。

生产环境使用 Redis 保存结果和处理锁；关闭 Redis 的本地环境自动使用进程内存储。

## 防重放

服务间接口可添加 `@ReplayProtected`，并要求提交：

- `X-Timestamp`：秒级 Unix 时间戳
- `X-Nonce`：8 到 128 位一次性随机串
- `X-Signature`：HMAC-SHA256 十六进制签名

签名原文：

```text
METHOD + "\n" + URI + "\n" + identity + "\n" + timestamp + "\n" + nonce
```

其中 `URI` 包含查询参数，`identity` 是认证用户或客户端身份。时间窗默认 5 分钟，nonce 默认保留
10 分钟且只能消费一次。签名、时间窗或 nonce 任一校验失败返回错误码 `1015`。

防重放默认关闭。启用前必须配置：

```dotenv
APP_REPLAY_PROTECTION_ENABLED=true
APP_REPLAY_SECRET=独立的随机HMAC密钥
```

## 可观测性

Actuator 暴露：

- `/actuator/health`：公开健康检查
- `/actuator/info`
- `/actuator/metrics`
- `/actuator/prometheus`

除健康检查外，其余 Actuator 端点要求 `admin.console.access` 权限。
