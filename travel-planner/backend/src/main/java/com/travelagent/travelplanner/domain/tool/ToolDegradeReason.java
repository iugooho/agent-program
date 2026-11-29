package com.travelagent.travelplanner.domain.tool;

/**
 * 降级原因。
 *
 * <p>外部数据源出问题时工具层不抛异常，只把原因放进这里，让上游（Agent 编排、行程引擎）
 * 自行决定是继续排期还是提示用户。取值覆盖《需求文档》异常流里列出的全部降级场景。</p>
 */
public enum ToolDegradeReason {

    /** 未降级，数据来自外部实时接口或本地库。 */
    NONE("数据正常"),

    /** 外部接口超时。 */
    TIMEOUT("外部接口超时"),

    /** 熔断器打开，本次调用没有真正发出。 */
    CIRCUIT_OPEN("外部接口已熔断"),

    /** 触发限流或配额耗尽。 */
    RATE_LIMITED("外部接口调用受限"),

    /** 外部接口返回错误状态或非法报文。 */
    SOURCE_ERROR("外部数据源返回错误"),

    /** 未配置数据源密钥，使用 Mock 数据。 */
    NOT_CONFIGURED("未配置数据源，使用演示数据"),

    /** 命中缓存但缓存已过期，仍返回给调用方。 */
    STALE_CACHE("返回的是已过期的缓存数据");

    private final String description;

    ToolDegradeReason(String description) {
        this.description = description;
    }

    /**
     * 面向用户的降级说明。
     *
     * @return 中文说明
     */
    public String description() {
        return description;
    }
}
