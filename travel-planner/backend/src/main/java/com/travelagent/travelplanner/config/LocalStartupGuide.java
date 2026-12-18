package com.travelagent.travelplanner.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 本机开发启动后的醒目入口提示。
 *
 * <p>直接写标准输出而不写日志文件：演示密码只在开发者控制台显示，不落盘。
 * 仅在 {@code local} profile 生效，生产环境不会打印账号密码。</p>
 */
@Component
@Profile("local")
@Order(Ordered.LOWEST_PRECEDENCE)
public class LocalStartupGuide implements ApplicationRunner {

    private static final String FRAME = "************************************************************************";

    private final String frontendUrl;
    private final String backendUrl;
    private final String agentUrl;
    private final String username;
    private final String password;
    private final String adminUsername;
    private final String adminPassword;

    /**
     * 从本机运行环境读取入口与演示账号。
     *
     * @param environment Spring 环境，包含 .env.local 加载的系统属性
     */
    public LocalStartupGuide(Environment environment) {
        this.frontendUrl = frontendUrl(environment);
        this.backendUrl = "http://localhost:" + environment.getProperty("server.port", "8080");
        this.agentUrl = trimSlash(environment.getProperty("APP_AGENT_BASE_URL", "http://127.0.0.1:18100"));
        this.username = environment.getProperty("app.dev-user.username", "demo");
        this.password = environment.getProperty("app.dev-user.password", "");
        this.adminUsername = environment.getProperty("app.dev-admin.username", "admin");
        this.adminPassword = environment.getProperty("app.dev-admin.password", "");
    }

    @Override
    public void run(ApplicationArguments args) {
        System.out.print(render());
        System.out.flush();
    }

    /**
     * 拼出控制台启动提示。
     *
     * @return 可直接打印的文本
     */
    String render() {
        String newline = System.lineSeparator();
        return newline + FRAME + newline
                + "  TripStar / 旅游规划智能体系统 已启动，请直接打开下面的网页地址" + newline
                + FRAME + newline
                + "  网页入口（浏览器打开） : " + frontendUrl + newline
                + "  后端健康检查（接口）   : " + backendUrl + "/api/v1/health" + newline
                + "  智能体健康检查（接口） : " + agentUrl + "/healthz" + newline
                + "  ----------------------------------------------------------------------" + newline
                + "  演示用户 : " + username + " / " + password + newline
                + "  管理员   : " + adminUsername + " / " + adminPassword + newline
                + "  ----------------------------------------------------------------------" + newline
                + "  以上为本机演示账号，来自 travel-planner/.env.local，仅在本机控制台显示。" + newline
                + "  若网页入口未打开，请确认已运行 IDEA 原生配置：TripStar - 启动整套。" + newline
                + FRAME + newline + newline;
    }

    private static String frontendUrl(Environment environment) {
        String explicit = environment.getProperty("APP_FRONTEND_URL", "").trim();
        if (!explicit.isEmpty()) {
            return trimSlash(explicit);
        }
        return "http://localhost:" + environment.getProperty("VITE_DEV_PORT", "5174");
    }

    private static String trimSlash(String value) {
        String trimmed = value == null ? "" : value.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
