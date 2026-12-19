package com.travelagent.travelplanner.common.error;

/**
 * 业务错误码表：前端只认 {@code code}，不解析 message 文案。
 *
 * <p>认证相关码值严格遵循接口设计文档；参数、路由和系统错误继续使用不冲突的扩展编号。
 * 前端只根据 {@code code} 判断分支，文案可以调整但码值不能复用。</p>
 */
public enum ErrorCode {

    /** 参数校验失败：字段缺失、格式错误或组合条件不满足。 */
    PARAM_INVALID(1000, "参数校验失败", 400),

    /** 请求体格式错误：body 不是合法 JSON 或字段类型不匹配。 */
    BODY_UNREADABLE(1008, "请求体格式错误", 400),

    /** 请求方法不支持。 */
    METHOD_NOT_ALLOWED(1009, "请求方法不支持", 405),

    /** 未登录、访问令牌无效或已经失效。 */
    UNAUTHENTICATED(401, "未登录或令牌失效", 401),

    /** 已登录但没有访问权限。 */
    FORBIDDEN(403, "无访问权限", 403),

    /** 资源不存在。 */
    RESOURCE_NOT_FOUND(404, "资源不存在", 404),

    /** 注册账号已存在。 */
    ACCOUNT_EXISTS(1001, "账号已存在", 409),

    /** 注册邮箱已存在。 */
    EMAIL_EXISTS(1002, "邮箱已存在", 409),

    /** 登录账号或密码错误。 */
    BAD_CREDENTIALS(1003, "账号或密码错误", 401),

    /** 邮箱验证码错误、已过期或已使用。 */
    EMAIL_CODE_INVALID(1004, "邮箱验证码错误或已过期", 400),

    /** 账号已被禁用。 */
    ACCOUNT_DISABLED(1005, "账号已禁用", 403),

    /** Refresh Token 无效或已经撤销。 */
    REFRESH_TOKEN_INVALID(1006, "Refresh Token 无效或已撤销", 401),

    /** 邮箱验证码发送过于频繁。 */
    EMAIL_CODE_TOO_FREQUENT(1007, "邮箱验证码发送过于频繁", 429),

    /** 当前操作需要先完成人机验证。 */
    CAPTCHA_REQUIRED(1010, "请先完成人机验证", 428),

    /** 人机验证答案或票据无效、已过期或已使用。 */
    CAPTCHA_INVALID(1011, "人机验证已失效，请重新验证", 400),

    /** 通用接口请求过于频繁。 */
    RATE_LIMITED(1012, "请求过于频繁，请稍后重试", 429),

    /** 幂等键格式非法或超过允许长度。 */
    IDEMPOTENCY_KEY_INVALID(1013, "幂等键格式不正确", 400),

    /** 相同幂等键的首次请求仍在处理中。 */
    IDEMPOTENCY_IN_PROGRESS(1014, "相同请求正在处理中，请稍后重试", 409),

    /** 防重放校验失败：时间戳越界、签名错误或 nonce 已使用。 */
    REPLAY_REJECTED(1015, "请求签名无效或已经过期", 401),
    /** 写请求缺少 X-Content-SHA256 摘要头（传输完整性校验开启且 required=true）。 */
    CONTENT_DIGEST_MISSING(1016, "缺少请求内容摘要", 400),

    /** 摘要头与实际请求体 SHA-256 不一致，请求体可能在传输中被改动。 */
    CONTENT_DIGEST_MISMATCH(1017, "请求内容摘要不匹配", 400),

    /** @DecryptRequestBody 接口的载荷解密失败：密文格式非法、密钥不匹配或内容被篡改。 */
    PAYLOAD_DECRYPT_FAILED(1018, "请求参数解密失败", 400),

    /** 请求体超过传输完整性校验的大小上限，拒绝继续读取以免占用过多内存。 */
    REQUEST_BODY_TOO_LARGE(1019, "请求体超过大小限制", 413),

    /** 行程不存在。 */
    ITINERARY_NOT_FOUND(2000, "行程不存在", 404),

    /** 行程生成失败：模型或外部工具的结果无法组装成行程。 */
    ITINERARY_GENERATION_FAILED(2001, "行程生成失败", 422),

    /** 行程版本已更新，乐观锁校验失败。 */
    ITINERARY_VERSION_CONFLICT(2002, "行程版本已更新，请刷新后重试", 409),

    /** 导出任务不存在。 */
    EXPORT_TASK_NOT_FOUND(2003, "导出任务不存在", 404),

    /** 导出文件不存在或已过期。 */
    EXPORT_FILE_NOT_FOUND(2004, "导出文件不存在或已过期", 404),

    /** 导出文件生成失败。 */
    EXPORT_RENDER_FAILED(2005, "导出文件生成失败", 500),

    /** 分享链接不存在或已失效。 */
    SHARE_LINK_INVALID(2006, "分享链接不存在或已失效", 404),

    /** 模型服务不可用：Key 失效、额度耗尽、上游 5xx，智能体已降级或中止。 */
    AGENT_MODEL_UNAVAILABLE(2200, "模型服务不可用", 503),

    /** 模型输出非法：不是合法 JSON、字段越界、成稿含未溯源的事实字段。 */
    AGENT_OUTPUT_INVALID(2201, "模型输出非法", 422),

    /** 数据源全部降级：五个取数工具都不可用，无法产出可信行程。 */
    AGENT_TOOLS_DEGRADED(2202, "数据源全部降级", 503),

    /** run 超时：超过 RUN_TIMEOUT_S 仍未收尾，已终止。 */
    AGENT_RUN_TIMEOUT(2203, "行程生成超时", 504),

    /** 追问次数用尽：缺参追问到上限仍未补齐，run 终止。 */
    AGENT_CLARIFY_EXHAUSTED(2204, "追问次数用尽，请补充完整信息后重试", 422),

    /** 同一行程已有一个 run 在跑：防止重复 generate 产出两个版本。 */
    AGENT_TRIP_CONFLICT(2205, "该行程正在生成中，请稍后再试", 409),

    /** 智能体服务不可达：8100 未启动、网络不通、内部令牌不匹配。 */
    AGENT_SERVICE_UNREACHABLE(2206, "智能体服务不可达", 503),

    /** 角色编码已存在。 */
    ROLE_CODE_EXISTS(3000, "角色编码已存在", 409),

    /** 内置角色不允许修改、停用或删除。 */
    ROLE_PROTECTED(3001, "内置角色不允许修改、停用或删除", 400),

    /** 角色当前状态不允许该操作。 */
    ROLE_STATE_INVALID(3002, "角色当前状态不允许该操作", 400),

    /** 权限编码已存在。 */
    PERMISSION_CODE_EXISTS(3003, "权限编码已存在", 409),

    /** 部门编码已存在。 */
    DEPARTMENT_CODE_EXISTS(3005, "部门编码已存在", 409),

    /** 内置权限不允许删除。 */
    PERMISSION_PROTECTED(3004, "内置权限不允许删除", 400),

    /** 对话不存在，或不属于当前用户。 */
    CONVERSATION_NOT_FOUND(4000, "会话不存在", 404),

    /** 消息不存在，或不属于当前会话。 */
    CHAT_MESSAGE_NOT_FOUND(4001, "消息不存在", 404),

    /** 助手回复生成失败。 */
    CHAT_GENERATION_FAILED(4002, "回复生成失败，请稍后重试", 502),

    /** 会话或消息当前状态不允许该操作。 */
    CHAT_STATE_INVALID(4003, "当前对话状态不支持该操作", 409),

    /** 规划请求不存在，或不属于当前用户。 */
    TRIP_REQUEST_NOT_FOUND(4004, "规划请求不存在", 404),

    /** 服务器内部错误：未预期的异常，细节只进日志。 */
    INTERNAL_ERROR(500, "内部服务器错误", 500);

    private final int code;
    private final String message;
    private final int httpStatus;

    ErrorCode(int code, String message, int httpStatus) {
        this.code = code;
        this.message = message;
        this.httpStatus = httpStatus;
    }

    /**
     * 业务码。
     *
     * @return 业务码
     */
    public int code() {
        return code;
    }

    /**
     * 默认提示文案。
     *
     * @return 默认提示文案
     */
    public String message() {
        return message;
    }

    /**
     * 该错误码对应的 HTTP 状态码。
     *
     * @return HTTP 状态码
     */
    public int httpStatus() {
        return httpStatus;
    }
}
