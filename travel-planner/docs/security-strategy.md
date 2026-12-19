# 安全策略实现说明

对应安全策略清单五条：配置加密、数据库敏感字段加密、传输数据安全校验、自定义注解解密后校验、SQL 注入/XSS/CSRF/SSRF/越权/上传漏洞的服务端校验。本文逐条给出实现位置、开关、使用方式与已知限制。

相关错误码（`docs/error-codes.md`）：`1015 REPLAY_REJECTED`、`1016 CONTENT_DIGEST_MISSING`、`1017 CONTENT_DIGEST_MISMATCH`、`1018 PAYLOAD_DECRYPT_FAILED`、`1019 REQUEST_BODY_TOO_LARGE`。

---

## 1. yml/properties 敏感配置信息加密

| 组件 | 位置 | 说明 |
| --- | --- | --- |
| 加解密核心 | `common/security/ConfigCipher.java` | AES-256-GCM，PBKDF2-HMAC-SHA256（65536 次）从主密钥 + 用途 label 派生 256 位密钥；密文格式 `ENC(base64(iv ‖ ciphertext ‖ tag))`，IV 随机 12 字节、tag 128 位 |
| 属性源包装 | `common/security/EncryptedPropertySource.java` | 读取时把形如 `ENC(...)` 的值解密，明文原样返回 |
| 启动注册 | `common/security/EncryptedConfigInitializer.java`（`META-INF/spring.factories` 注册为 `ApplicationContextInitializer`） | 在 Bean 创建前包装环境属性源。`app.config.master-key` 为空则不解密、行为不变；长度不足 32 抛出启动异常 |
| 命令行工具 | `common/security/ConfigEncryptCli.java` | 生成可直接粘贴的 `ENC(...)` 密文 |

**用途 label 隔离**：`config-v1`（配置文件）、`field-v1`（数据库字段）、`field-hash-v1`（字段等值指纹）、`transport-v1`（传输载荷），不同用途派生不同密钥，互不复用。

**配置项**

| 配置 | 环境变量 | 默认 | 说明 |
| --- | --- | --- | --- |
| `app.config.master-key` | `APP_CONFIG_MASTER_KEY` | 主配置为空；`local` profile 为开发默认值 | 主密钥（≥32 字符）。生产必须由环境变量注入，不得写入仓库 |

**生成密文**

```powershell
$env:APP_CONFIG_MASTER_KEY = "<至少 32 字符的主密钥>"
java -cp target/classes com.travelagent.travelplanner.common.security.ConfigEncryptCli "<明文>"
# 输出 ENC(...)，粘贴到 yml 对应配置项
```

**已加密的配置**：`application-local.yml` 的 `app.security.defaults.jwt-secret` 已改为 `ENC(...)`，本地默认 JWT 密钥不再明文出现；生产 `APP_JWT_SECRET` 仍可用环境变量直接覆盖。数据库口令、Redis 口令、邮箱口令、第三方 key 等其它敏感项沿用 `${ENV:default}` 占位符，部署时通过环境变量注入即可；若需写入配置文件，同样用 CLI 生成 `ENC(...)`。

**切换流程（一次性）**

1. 用 `APP_CONFIG_MASTER_KEY` 注入主密钥并妥善保管（丢失后无法解密已加密配置）。
2. 用 CLI 重新生成密文写入 yml；或先在未配主密钥的情况下保持明文运行。
3. 重启服务。后续切换主密钥需要重新生成所有 `ENC(...)` 密文。

**已知限制**：

- 主密钥以环境变量/内存中的字符串存在；不会落盘，但进程内存 dump 时可见。
- 只解密整值形如 `ENC(...)` 的配置项；嵌在更复杂字符串中间的 `ENC(...)` 不会自动替换（占位符 `${ENV:ENC(...)}` 以环境变量优先，环境变量缺省时才会解析到 `ENC(...)`，该路径下同样不会解密，建议把密文写在 yml 的独立值上）。
- `application-local.yml` 提供的是本地开发默认主密钥，生产 profile 不会加载它。

---

## 2. 数据库敏感数据加密

| 组件 | 位置 | 说明 |
| --- | --- | --- |
| 字段加解密器 | `common/security/SensitiveFieldCipher.java` | `encrypt` / `decrypt` / `hash`。密文格式 `enc:v1:<base64(iv‖ct‖tag)>`（`field-v1` 标签），随机 IV；`hash` 为 HMAC-SHA256（`field-hash-v1` 标签，输入 trim 后小写）用于等值查找 |
| 迁移 | `db/migration/V45__sensitive_field_encryption.sql`、`V46__widen_users_phone_for_encryption.sql` | V45 新增 `users.email_hash VARCHAR(64)`（`uk_users_email_hash` 唯一索引，密文随机 IV 后改用该列保证邮箱唯一）并把 `users.email` 加宽到 `VARCHAR(400)` 以容纳最长 254 字符邮箱的密文；V46 把 `users.phone` 加宽到 `VARCHAR(128)` 以容纳密文 |
| 写读路径 | `MyBatisUserRepository.java`、`AdminUserService.java`、`MyBatisRbacRepository.java` | 写入时对 `email`/`phone` 加密并写 `email_hash`；读取时解密后回填领域对象。无 `enc:v1:` 前缀的旧明文原样返回，平滑兼容 |
| 查询路径 | `UserAccountMapper.java` | `findByEmail` 同时匹配 `email_hash = #{hash}` 与明文（兼容历史行）；更新/软删除同步维护 `email_hash` |

**配置项**

| 配置 | 环境变量 | 默认 | 说明 |
| --- | --- | --- | --- |
| `app.security.field-encryption.enabled` | `APP_FIELD_ENCRYPTION_ENABLED` | 全局 `false`；`local` profile `true` | 开启后必须有 `app.config.master-key`，且各节点密钥一致 |

**范围**：`users.email`、`users.phone`。密码此前已使用 BCrypt（`password_hash`），不改动。

**已知限制**

- 升级前已存在的明文邮箱/手机号在下一次更新前保持明文；未提供批量加密迁移脚本，可按需新增一次性迁移任务。
- 后台搜索框输入完整邮箱（关键字含 `@`）时，服务层同时按 `email_hash` 做等值匹配，管理用户列表与用户画像列表在加密开启后仍能搜到对应账号；只输入邮箱片段（如 `alice@`）做模糊匹配时，加密行仍无法命中，需输入完整邮箱。列表页展示的邮箱经解密后正常返回。
- 开启后更换主密钥会导致旧密文解密失败（`SensitiveFieldCipher.decrypt` 记 warn 日志并返回原值），需要先解密再重新加密。
- `email_hash` 是确定性指纹，能支持等值查询，但相同邮箱会产生相同指纹（无法免除这一点）。

---

## 3. 传输数据安全校验

| 组件 | 位置 | 说明 |
| --- | --- | --- |
| 请求体摘要过滤器 | `common/security/ContentIntegrityFilter.java`（`@Order(HIGHEST_PRECEDENCE + 15)`） | 对 `/api/**` 下 `POST/PUT/PATCH/DELETE` 且 `Content-Type` 为 `application/json` 的非空请求体计算 SHA-256，与请求头 `X-Content-SHA256`（十六进制，大小写不敏感，常量时间比对）核对。校验通过后把缓存体交给下游（`CachedBodyHttpServletRequest`）。路径判断走 `RequestPaths` 归一化（解码 `%XX`、去 `;矩阵参数`、折叠重复斜杠），`/%61pi/...`、`/api;x=1/...` 等写法同样受校验 |
| 内部接口令牌 | `config/InternalTokenFilter.java` | `/internal/**` 校验 `X-Internal-Token`（常量时间比较，与 SecurityConfig 中 `/internal/**` permitAll 配合）；路径前缀同样经 `RequestPaths` 归一化，`/%69nternal/...`、`/internal;x=1/...` 不能绕过令牌校验 |
| 通用限流 | `config/RateLimitFilter.java` | 基于客户端 IP 的接口限流；是否属于 `/api/` 以及认证/验证码接口分桶都使用 `RequestPaths` 归一化后的路径，编码或矩阵参数写法不能绕过限流或错用普通额度 |
| 前端签名 | `frontend/src/api/http.ts` | 请求拦截器对写方法的普通对象/字符串请求体用 WebCrypto（`crypto.subtle.digest('SHA-256')`）计算摘要并加 `X-Content-SHA256`；刷新令牌的 `axios.post` 同样附加。`FormData`/`Blob`/`ArrayBuffer` 等二进制请求体跳过 |
| 文件校验 | `LocalAvatarStorage.java`、`LocalExportFileStorage.java` | 头像：大小上限 2MB、仅 JPEG/PNG、源图最长边 ≤4096、统一重编码为 512×512 PNG、UUID 文件名并做路径归一化；导出文件记录 SHA-256，仅在存储根目录内解析 |
| 防重放（已有） | `RequestProtectionFilter.java`、`ReplayProtectionService.java`、`@Idempotent`、`@ReplayProtected` | 时间窗 + nonce + HMAC（默认关闭，见限制） |

**配置项**

| 配置 | 环境变量 | 默认 | 说明 |
| --- | --- | --- | --- |
| `app.security.transport-integrity.enabled` | `APP_TRANSPORT_INTEGRITY_ENABLED` | `false` | 开启后缺失摘要头按 `required` 处理 |
| `app.security.transport-integrity.required` | `APP_TRANSPORT_INTEGRITY_REQUIRED` | `true` | 缺少摘要头时是否拒绝（400 `1016`）；摘要不匹配始终拒绝（400 `1017`） |
| `app.security.transport-integrity.max-body-bytes` | `APP_TRANSPORT_INTEGRITY_MAX_BODY_BYTES` | `2097152` | 读取 JSON 请求体做摘要时的字节上限，超过回 413 `1019`（`0` 表示不限制） |

**错误码**：`1016 CONTENT_DIGEST_MISSING`、`1017 CONTENT_DIGEST_MISMATCH`、`1019 REQUEST_BODY_TOO_LARGE`。

**开启步骤**：前端发版带上摘要头（已内置在 `http.ts`）→ 设置 `APP_TRANSPORT_INTEGRITY_ENABLED=true` 重启。其他调用方（脚本、第三方）必须同步加摘要头，否则写请求会被拒绝；灰度期可把 `required` 设为 `false` 观察。

**已知限制**

- 浏览器 `crypto.subtle` 只在安全上下文（https 或 localhost）可用；其它环境退化为不带摘要头，由后端的 `enabled/required` 决定放行与否。
- `crypto.subtle.digest` 计算的是请求体字节的摘要，axios 默认用 `JSON.stringify` 序列化；如果发送前经过自定义 `transformRequest` 再序列化，需要同步调整 `http.ts`。
- multipart 上传不参与摘要校验（由上面的文件校验覆盖）；摘要校验只防篡改/丢失，不替代传输加密（TLS）。
- 防重放机制（`app.security.replay.enabled`）前端尚未实现签名，保持默认关闭；后端组件与单测已存在，可按 `docs/request-protection.md` 接入。

---

## 4. 使用自定义注解对接口参数进行解密后校验

| 组件 | 位置 | 说明 |
| --- | --- | --- |
| 注解 | `common/security/DecryptRequestBody.java` | 可标在 `@RequestBody` 参数（或处理方法）上 |
| 处理 | `common/security/DecryptedRequestBodyAdvice.java`（`@RestControllerAdvice` + `RequestBodyAdvice`） | 反序列化前按上限读取原始请求体（复用 `app.security.transport-integrity.max-body-bytes`，超限回 413 `1019`，不再无上限 `readAllBytes`）；若为 JSON 字符串且内容为 `ENC(...)`，用 `transport-v1` 密钥解密成普通 JSON 再交给消息转换器；解密后的 DTO 照常走 Jackson 绑定与 `@Valid` 校验。明文 JSON 原样透传，便于接口平滑迁移 |

**客户端格式**：请求体是一个 JSON 字符串，其值为加密后的完整 JSON 对象：

```json
"ENC(base64(iv‖ciphertext‖tag))"
```

服务端生成示例（Java，密钥与后端 `app.config.master-key` 相同）：

```java
String payload = "{\"nickname\":\"新的昵称\"}";
String token = ConfigCipher.encryptValue(masterKey, "transport-v1", payload);
// 发送的请求体： "\"" + token + "\""
```

服务端接口只需在参数上加 `@Valid @RequestBody @DecryptRequestBody`。解密失败（格式非法、密钥不对、标签不匹配、被篡改）统一抛 `BusinessException(PAYLOAD_DECRYPT_FAILED)` → 400 `1018`。

**已接线的接口**：`auth/api/AuthController.java` 的 `POST /api/v1/auth/login` 与 `POST /api/v1/auth/register` 的请求体参数已标注 `@DecryptRequestBody` —— 明文 JSON 照常通过，客户端也可以发送 `ENC(...)` 加密载荷，服务端解密后再做 DTO 绑定与 `@Valid` 校验；`AuthIntegrationTest.loginAcceptsEncryptedRequestBodyBeforeValidation` 端到端守护这条链路。

**已知限制**

- 仅支持「整个请求体是 JSON 字符串」这一种包装形式；明文 JSON 仍然放行，不是强制加密（需要强制时应在网关层或过滤器层再做要求）。
- 解密使用服务端同一主密钥派生的 `transport-v1` 钥匙，前端需要能拿到该钥匙才能构造密文；当前前端 `http.ts` 只做摘要，不做请求体加密。适合脚本/合作方接口。
- 注解处理在 Bean Validation 之前，解密后格式错误会表现为普通反序列化/校验失败；解密失败本身由全局异常处理器返回 `1018`。

---

## 5. SQL 注入、XSS、CSRF、SSRF、越权、上传的服务端校验

### SQL 注入
- MyBatis 映射中查询/写入参数全部使用 `#{}` 预编译占位符（未发现 `${}` 拼接）；动态排序字段由服务端白名单枚举生成；JDBC 直连查询（`JdbcTravelSearchFacade` 等）使用 `PreparedStatement`。异常统一转 `ApiResponse`，不回显 SQL 或堆栈。

### XSS
- 新增校验注解 `common/security/NoHtml.java` + `NoHtmlValidator.java`：拒绝 HTML 标签（`<tag ...>`）、`javascript:`/`vbscript:`/`data:text/html` 伪协议与 `on*=` 内联事件；`3<5` 这类普通文本不误伤。
- 已应用：`auth/api/ProfileUpdateRequest.java` 的 `nickname`、`bio`（`@Size` 旁加 `@NoHtml`）。
- 输出侧：前端 Vue 模板默认转义、`frontend/src/utils/markdown.ts` 对 Markdown 渲染前 `escapeHtml`；`SecurityConfig` 设置 CSP 等安全响应头；`frontend/nginx.conf` 也有 CSP 配置。

### CSRF
- 认证使用 `Authorization: Bearer` 请求头，不依赖 Cookie，浏览器不会自动携带，经典 CSRF 面很小；`SecurityConfig` 关闭了 `csrf(csrf -> csrf.disable())`（无 Cookie 场景下的常见做法）。
- 防御纵深：新增 `common/security/OriginCheckFilter.java`（`@Order(HIGHEST_PRECEDENCE + 16)`，默认开启）：对 `/api/**` 的 `POST/PUT/PATCH/DELETE`，若带 `Origin` 必须同源或命中 `app.cors.allowed-origins`；无 `Origin` 时检查 `Referer` 来源；`Origin: null` 拒绝；两者都无（curl、服务间调用）放行。同源判断会同时参考 `X-Forwarded-Proto` 首值（TLS 在 nginx 等反向代理终止时后端看到的是 http，需借助该头与浏览器的 https Origin 对齐）并忽略 Host 上的默认端口（:80/:443）。路径前缀判断经 `common/security/RequestPaths.java` 归一化（解码 `%XX`、去 `;矩阵参数`、折叠 `//`），避免通过编码路径绕过。
- 开关：`app.security.csrf.origin-check-enabled`（环境变量 `APP_CSRF_ORIGIN_CHECK_ENABLED`，默认 `true`）。

### SSRF
- 新增 `common/security/OutboundUrlPolicy.java`：`requireSafeHttpUrl(url[, allowLoopback])`，仅允许 http/https、拒绝含 userinfo 的 URL、拒绝 `localhost`/`*.localhost`/`*.local`/`*.internal`/云元数据主机名，拒绝回环、私网（10/8、172.16/12、192.168/16）、链路本地（169.254/16 含元数据）、0.0.0.0、CGNAT 100.64/10、198.18/15、IPv6 唯一本地 fc00::/7 与链路本地 fe80::/10；十进制/十六进制/八进制/短段等非标准数字 IP 写法（`2130706433`、`0x7f000001`、`0177.0.0.1`、`127.1`）按 IP 字面量同等拦截。
- 现状（**已接线**）：所有出站客户端在创建时都会用本类校验目标地址——`AmapClient`（`app.travel.amap.base-url`）、`QWeatherClient`（`app.travel.weather.base-url`）、`AgentServiceClientConfig`（`app.agent.base-url`）、`AgentEventStreamClient`（构造函数校验 `app.agent.base-url`）、`SearchFacadeConfiguration`（`app.search.es.uris` 每个地址与 `app.search.es.embedding-endpoint`）。校验失败启动即抛 `PARAM_INVALID`（「出站地址被安全策略禁止」），配置被改成内网/元数据地址时直接起不来。
- 开关：`app.security.outbound.allow-loopback`（环境变量 `APP_OUTBOUND_ALLOW_LOOPBACK`，默认 `false`；`application-local.yml` 默认 `true`，因为本地自建 ES `9200` / embedding `8101` / agent-service `18100` 都走 `127.0.0.1`）。
- 仍存在的缺口：`EmbeddingEncoder`/`ElasticsearchSearchFacade` 内部发送请求时用的 URI 由配置拼接，未做**请求期**二次校验；防 DNS rebinding 需在 HTTP 客户端实现层做解析后校验。若后续出现用户可传入 URL 的功能（Webhook、代理抓取等），在发请求前调用 `OutboundUrlPolicy.requireSafeHttpUrl` 即可。

### CSV 公式注入
- 审计日志 CSV 导出 `GET /api/v1/admin/audit-logs/export` 的 `AdminAuditLogController.csv` 会把单元格以 `=`、`+`、`-`、`@`、Tab、回车开头的值统一加 `'` 前缀降级为纯文本，避免 `actorName`/`path`/`detail` 等攻击者可控字段在 Excel/Sheets 打开时被当公式执行。

### 越权
- 已有：112 处 `@PreAuthorize` + RBAC 权限码、多处按 `user_id` 过滤。
- 导出文件下载 `GET /api/v1/export-files/{fileId}/content` 是 `permitAll`，靠临时 `downloadToken` 鉴权：`ItineraryApplicationService.download` 强制要求非空令牌且常量时间比对，缺令牌/空令牌一律按 `EXPORT_FILE_NOT_FOUND`（2004）处理，避免只凭文件主键遍历下载他人行程导出文件。
- 行程生成 run 级接口（补参续跑、取消、状态、成稿、知识命中、改稿、SSE 事件流）此前只校验通用权限码、不校验 `tripId` 归属，任何登录用户可用他人 `tripId/runId` 读写他人行程；`AgentController` 现统一经 `PlanningSessionService.requireOwnership`（按 `user_id + trip_id` 校验归属）拦截，非本人 `tripId` 回 `404 RESOURCE_NOT_FOUND`，不触达智能体侧。

### 上传漏洞
- 仅头像上传接口 `POST /api/v1/users/me/avatar`；`LocalAvatarStorage` 校验大小、类型、解码后的真实图片（`ImageIO`）、最大边，统一重编码为 PNG 并随机 UUID 命名；读取接口按文件名正则匹配并做路径归一化防目录穿越。导出文件 `LocalExportFileStorage` 以相对路径 + `normalize/startsWith(root)` 约束。

### WebSocket（STOMP）
- 握手：`config/StompHandshakeAuthInterceptor.java` 校验查询参数里的 accessToken，并检查 `SessionRevocationStore`（已撤销会话回 401），与 REST 侧 `JwtAuthenticationFilter` 一致。
- 订阅：`StompSubscriptionAuthInterceptor` 限制 `/topic/stats/**` 与 `/topic/support/admin` 仅 `ADMIN` / `SUPER_ADMIN`，`/topic/support/user/{userId}` 只能订自己的。
- 发送：客户端 `SEND` 帧只允许 `/app/**` 应用前缀（`/app/support.send`），直接 SEND 到 `/topic/**` 一律拒绝 —— SimpleBroker 对客户端 MESSAGE 帧会直接广播给订阅者，不拦即可伪造统计/客服推送。该限制不随 `APP_WS_AUTH_ENABLED` 关闭。
- 账号禁用：`AdminUserService.updateStatus` 在 `ACTIVE → DISABLED` 时调用 `AccountSecurityService.revokeAllSessions`，已签发 accessToken 的 REST 与 WS 通道立即失效。
- 已知限制：`/topic/trips/{tripId}` 订阅尚未按行程归属校验（当前无服务端发布者）。

---

## 测试

新增测试（`backend/src/test/java/com/travelagent/travelplanner/common/security/`）共 54 个用例：

- `ConfigCipherTest`（7）、`SensitiveFieldCipherTest`（7）、`EncryptedPropertySourceTest`（5，含 application-local.yml 密文与默认主密钥一致性的守护用例）
- `ContentIntegrityFilterTest`（10，含 2 MiB 上限回 413 与编码/矩阵参数路径）、`DecryptedRequestBodyAdviceTest`（8，含 `@Valid` 在解密后仍生效、明文透传、密钥错误、非法密文、请求体超上限回 413）
- `OriginCheckFilterTest`（9，含反向代理终止 TLS 时 `X-Forwarded-Proto` 同源用例与编码/矩阵参数路径）、`OutboundUrlPolicyTest`（6）、`NoHtmlValidatorTest`（2）

过滤器路径归一化补充用例（`backend/src/test/java/com/travelagent/travelplanner/config/`）：`InternalTokenFilterTest`（5，含编码/矩阵参数/重复斜杠拼出的内部路径回 401）、`RateLimitFilterTest`（1，编码/矩阵参数/重复斜杠的认证接口路径仍走认证额度并被限流）。

WebSocket / 账号禁用补充用例：`StompHandshakeAuthInterceptorTest`（5，新增已撤销会话握手回 401）、`StompSubscriptionAuthInterceptorTest`（8，新增客户端 SEND 到 `/topic/**` 被拒、SEND 到 `/app/**` 放行、关闭鉴权开关仍拒绝）、`AdminUserServiceTest`（9，新增禁用账号撤销全部会话、启用不撤销）。

导出下载补充用例：`ItineraryApplicationServiceTest`（27，新增缺令牌/空令牌下载一律回 2004）。

run 级越权补充用例：`AgentControllerTest`（7，新增非本人 `tripId` 的 run 级接口回 404 且不触达智能体）。

CSV 公式注入补充用例：`AdminAuditLogCsvSanitizerTest`（2，公式触发字符加 `'` 前缀、普通/含逗号引号字段正确转义）。

注解解密与出站校验接线用例：`AuthIntegrationTest`（12，新增登录接口接受 `ENC(...)` 加密请求体、解密后再做 DTO 绑定与校验的端到端用例）、`AgentServiceClientConfigTest`（2，未放行回环时拒绝 `127.0.0.1` 的智能体地址、local 放行）。

全量回归：`mvn -B -o -Pquality test` → 613 tests，0 failures，0 errors（4 skipped）；`mvn -B -o -Pquality checkstyle:check` → 0 violations；前端 `npm run typecheck` 通过、`npm test` 29 文件 116 用例通过。
