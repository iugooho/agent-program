package com.travelagent.travelplanner.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/** 本机启动提示必须把网页入口和演示账号放到同一块醒目区域。 */
class LocalStartupGuideTest {

    @Test
    void rendersFrontendUrlAndLocalDemoAccountsTogether() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("server.port", "18080")
                .withProperty("VITE_DEV_PORT", "15174")
                .withProperty("APP_AGENT_BASE_URL", "http://127.0.0.1:18100/")
                .withProperty("app.dev-user.username", "demo")
                .withProperty("app.dev-user.password", "Demo-Local-Pass!")
                .withProperty("app.dev-admin.username", "admin")
                .withProperty("app.dev-admin.password", "Admin-Local-Pass!");

        String guide = new LocalStartupGuide(environment).render();

        assertThat(guide)
                .contains("TripStar / 旅游规划智能体系统 已启动")
                .contains("网页入口（浏览器打开） : http://localhost:15174")
                .contains("http://localhost:18080/api/v1/health")
                .contains("http://127.0.0.1:18100/healthz")
                .contains("演示用户 : demo / Demo-Local-Pass!")
                .contains("管理员   : admin / Admin-Local-Pass!")
                .contains("仅在本机控制台显示");
    }

    @Test
    void explicitFrontendUrlOverridesDerivedAddress() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("APP_FRONTEND_URL", "http://localhost:5174/")
                .withProperty("VITE_DEV_PORT", "15174");

        String guide = new LocalStartupGuide(environment).render();

        assertThat(guide).contains("网页入口（浏览器打开） : http://localhost:5174" + System.lineSeparator());
    }
}
