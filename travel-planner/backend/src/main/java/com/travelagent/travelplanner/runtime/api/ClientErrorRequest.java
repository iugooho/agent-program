package com.travelagent.travelplanner.runtime.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/**
 * 浏览器运行时错误。
 *
 * <p>字段长度上限与前端 {@code telemetry/errors.ts} 的截断规则一致，前端已经截过一次，
 * 这里再校验一次是为了挡住手写请求：超长正文会把日志行和数据库列撑坏。</p>
 *
 * @param kind 错误类型：runtime / unhandledrejection / manual
 * @param message 错误消息
 * @param source 出错脚本地址
 * @param stack 调用栈
 * @param route 出错页面路由
 * @param line 行号
 * @param column 列号
 * @param clientTime 浏览器本地时间
 */
@Schema(description = "浏览器运行时错误")
public record ClientErrorRequest(
        @NotBlank @Size(max = 32) String kind,
        @NotBlank @Size(max = 500) String message,
        @Size(max = 1000) String source,
        @Size(max = 4000) String stack,
        @Size(max = 200) String route,
        @Min(0) Integer line,
        @Min(0) Integer column,
        @Size(max = 40) String clientTime) {
}
