# 本次交付范围

## 接口口径

《六人小组纵向分工方案 V2.2》的原始目标是 58 个接口，其中 A 板块包含 14 个账号与权限接口。
本次交付不实现微信开放平台扫码登录，因此接口范围调整如下：

| 范围 | 原目标 | 本次交付 |
| --- | ---: | ---: |
| A 平台底座与账号权限 | 14 | 9 |
| 全系统接口 | 58 | 53 |

保留的 A 板块接口：

- `POST /api/v1/auth/register`
- `POST /api/v1/auth/login`
- `POST /api/v1/auth/refresh`
- `POST /api/v1/auth/logout`
- `POST /api/v1/auth/email-code`
- `GET /api/v1/users/me`
- `PUT /api/v1/users/me`
- `GET /api/v1/users/me/preferences`
- `PUT /api/v1/users/me/preferences`

延期接口：

- `POST /api/v1/auth/wechat/login-url`
- `GET /api/v1/auth/wechat/callback`
- `POST /api/v1/auth/wechat/exchange`
- `POST /api/v1/auth/wechat/register`
- `POST /api/v1/auth/wechat/bind-account`

## 验收约束

- 本次只验收账号密码和邮箱验证码两种登录方式。
- `user_wechat_identities` 表、微信 state/ticket 缓存和前端扫码页均不在本次范围。
- 需求文档、接口统计、演示脚本和答辩材料统一使用 53 个接口口径。
