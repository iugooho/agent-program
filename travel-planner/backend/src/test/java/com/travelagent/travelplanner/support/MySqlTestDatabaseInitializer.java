package com.travelagent.travelplanner.support;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.travelagent.travelplanner.config.LocalEnvironment;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;

/**
 * 集成测试启动前重建独立的 MySQL 测试 schema。
 *
 * <p>测试不再使用 H2 方言替身：同一个 JVM 只在第一次创建 Spring 上下文前删库重建
 * {@code travel_test}，之后各测试类像以前共享同一内存库一样共享它。每次 Maven 启动
 * 都是新 JVM，因此每轮测试都从空库开始。只允许删除以 {@code _test} 结尾的 schema。</p>
 */
public final class MySqlTestDatabaseInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    private static final AtomicBoolean PREPARED = new AtomicBoolean();
    private static final String DEFAULT_URL = "jdbc:mysql://127.0.0.1:3306/travel_test";
    private static final Pattern JDBC = Pattern.compile("^jdbc:mysql://([^/]+)/([A-Za-z0-9_]+)(?:\\?.*)?$");

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        if (!PREPARED.compareAndSet(false, true)) {
            return;
        }
        LocalEnvironment.load();
        String configured = System.getenv("TEST_DB_URL");
        if (configured == null || configured.isBlank()) {
            configured = System.getProperty("TEST_DB_URL", DEFAULT_URL);
        }
        Matcher matcher = JDBC.matcher(configured);
        if (!matcher.matches() || !matcher.group(2).endsWith("_test")) {
            throw new IllegalStateException("测试库名必须以 _test 结尾，拒绝清理未知数据库");
        }
        String hostPort = matcher.group(1);
        String schema = matcher.group(2);
        String user = System.getenv().getOrDefault("DB_USERNAME", System.getProperty("DB_USERNAME", "root"));
        String password = System.getenv().getOrDefault("DB_PASSWORD", System.getProperty("DB_PASSWORD", ""));
        Map<String, Object> overrides = new HashMap<>();
        overrides.put("spring.datasource.url", configured);
        overrides.put("spring.datasource.username", user);
        overrides.put("spring.datasource.password", password);
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("mysqlTestDatabase", overrides));
        // Spring Boot 的配置导入可能已经解析过 application.properties 中的占位符，直接补最终键。
        System.setProperty("spring.datasource.url", configured);
        System.setProperty("spring.datasource.username", user);
        System.setProperty("spring.datasource.password", password);
        String server = "jdbc:mysql://" + hostPort
                + "/?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai";
        try (Connection connection = DriverManager.getConnection(server, user, password);
             Statement statement = connection.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS `" + schema + "`");
            statement.execute("CREATE DATABASE `" + schema
                    + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        } catch (SQLException exception) {
            throw new IllegalStateException("无法准备 MySQL 测试库 " + schema + "：" + exception.getMessage(), exception);
        }
    }
}
