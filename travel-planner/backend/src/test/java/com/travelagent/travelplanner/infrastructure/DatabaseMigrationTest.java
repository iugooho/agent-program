package com.travelagent.travelplanner.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import com.travelagent.travelplanner.config.LocalEnvironment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 迁移脚本冒烟测试：在真实 MySQL 8 上完整执行通用迁移与 MySQL 专属迁移。
 *
 * <p>每个场景创建独立的临时 schema，结束后清理，不接触开发库或集成测试主库。</p>
 */
class DatabaseMigrationTest {

    private static final String USER;
    private static final String PASSWORD;
    private static final String[] LOCATIONS = {"classpath:db/migration", "classpath:db/migration-mysql"};
    private static final List<String> CREATED = new ArrayList<>();
    private static final Pattern MIGRATION_FILE = Pattern.compile("^V\\d+__.*\\.sql$");

    static {
        LocalEnvironment.load();
        USER = envOrProperty("DB_USERNAME", "root");
        PASSWORD = envOrProperty("DB_PASSWORD", "");
    }

    @AfterEach
    void dropTemporarySchemas() throws SQLException {
        for (String name : CREATED) {
            try (Connection connection = DriverManager.getConnection(serverUrl(), USER, PASSWORD);
                 Statement statement = connection.createStatement()) {
                statement.execute("DROP DATABASE IF EXISTS `" + name + "`");
            }
        }
        CREATED.clear();
    }

    private static String envOrProperty(String key, String fallback) {
        String environment = System.getenv(key);
        return environment != null ? environment : System.getProperty(key, fallback);
    }

    private static String serverUrl() {
        String raw = envOrProperty("TEST_DB_URL", envOrProperty("DB_URL", "jdbc:mysql://127.0.0.1:3306/travel"));
        Matcher matcher = Pattern.compile("^jdbc:mysql://([^/]+)/.*$").matcher(raw);
        if (!matcher.matches()) {
            throw new IllegalStateException("无法从数据库连接串解析 MySQL 主机");
        }
        return "jdbc:mysql://" + matcher.group(1)
                + "/?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai";
    }

    private static String freshDatabase(String name) throws SQLException {
        if (!Pattern.matches("[a-z][a-z0-9_]*_test", name)) {
            throw new IllegalArgumentException("临时测试 schema 名称必须以 _test 结尾");
        }
        try (Connection connection = DriverManager.getConnection(serverUrl(), USER, PASSWORD);
             Statement statement = connection.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS `" + name + "`");
            statement.execute("CREATE DATABASE `" + name
                    + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        }
        CREATED.add(name);
        return "jdbc:mysql://" + serverUrl().replaceFirst("^jdbc:mysql://([^/]+)/.*$", "$1") + "/" + name
                + "?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai"
                + "&useSSL=false&allowPublicKeyRetrieval=true&rewriteBatchedStatements=true";
    }

    @Test
    @DisplayName("Flyway 在真实 MySQL 8 上完整执行迁移脚本")
    void migrationsApplyCleanly() throws Exception {
        String url = freshDatabase("migration_test");
        Flyway.configure()
                .dataSource(url, USER, PASSWORD)
                .locations(LOCATIONS)
                .load()
                .migrate();

        try (Connection connection = DriverManager.getConnection(url, USER, PASSWORD);
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    INSERT INTO users (username, email, password_hash, nickname)
                    VALUES ('tester', 'tester@example.com', '$2a$10$placeholder', 'tester')
                    """);

            try (ResultSet row = statement.executeQuery("SELECT COUNT(*) FROM sys_role")) {
                assertTrue(row.next());
                assertEquals(3, row.getInt(1), "应初始化三个基础角色");
            }

            try (ResultSet row = statement.executeQuery("SELECT COUNT(*) FROM sys_permission")) {
                assertTrue(row.next());
                assertEquals(44, row.getInt(1),
                        "应初始化九个基础权限、八个权限目录、两个对话权限、八个旅行工具权限，"
                                + "V25 的审核目录与三个后台权限点，V34 的四个动作权限，"
                                + "V36 的三个运行日志权限点，以及 V43 的六个后台细分权限点");
            }

            try (ResultSet row = statement.executeQuery(
                    "SELECT COUNT(*) FROM sys_permission WHERE built_in = TRUE")) {
                assertTrue(row.next());
                assertEquals(31, row.getInt(1),
                        "V6/V7/V20/V25/V34/V36/V43 应将基础权限、模块目录、运行日志与后台细分权限标记为内置权限");
            }

            try (ResultSet row = statement.executeQuery("""
                    SELECT COUNT(*)
                    FROM sys_permission
                    WHERE type = 'CATALOG'
                      AND status = 'ACTIVE'
                    """)) {
                assertTrue(row.next());
                assertEquals(10, row.getInt(1), "V7/V20/V25/V34 应初始化十个权限目录");
            }

            try (ResultSet row = statement.executeQuery(
                    "SELECT COUNT(*) FROM sys_permission_package")) {
                assertTrue(row.next());
                assertEquals(5, row.getInt(1), "V8 应初始化五个权限包");
            }

            try (ResultSet row = statement.executeQuery(
                    "SELECT COUNT(*) FROM sys_permission_package_item")) {
                assertTrue(row.next());
                assertEquals(13, row.getInt(1), "V8/V34 应初始化权限包权限项");
            }

            try (ResultSet row = statement.executeQuery(
                    "SELECT COUNT(*) FROM sys_permission_dependency")) {
                assertTrue(row.next());
                assertEquals(15, row.getInt(1), "V8/V34/V43 应初始化权限依赖（V43 补齐后台细码的读写与总闸依赖）");
            }

            try (ResultSet row = statement.executeQuery(
                    "SELECT COUNT(*) FROM sys_permission WHERE risk_level = 'HIGH'")) {
                assertTrue(row.next());
                assertEquals(2, row.getInt(1), "V8 应标记两个高风险权限");
            }

            try (ResultSet row = statement.executeQuery(
                    "SELECT COUNT(*) FROM sys_department WHERE status = 'ACTIVE'")) {
                assertTrue(row.next());
                assertEquals(3, row.getInt(1), "V9 应初始化总部、技术部和运营部");
            }

            try (ResultSet row = statement.executeQuery("""
                    SELECT code, data_scope
                    FROM sys_role
                    WHERE code IN ('USER', 'ADMIN', 'SUPER_ADMIN')
                    ORDER BY code
                    """)) {
                assertTrue(row.next());
                assertEquals("ADMIN", row.getString("code"));
                assertEquals("DEPT_AND_CHILD", row.getString("data_scope"));
                assertTrue(row.next());
                assertEquals("SUPER_ADMIN", row.getString("code"));
                assertEquals("ALL", row.getString("data_scope"));
                assertTrue(row.next());
                assertEquals("USER", row.getString("code"));
                assertEquals("SELF", row.getString("data_scope"));
            }

            try (ResultSet row = statement.executeQuery("""
                    SELECT COUNT(*)
                    FROM information_schema.tables
                    WHERE table_schema = DATABASE()
                      AND LOWER(table_name) = 'travel_plan'
                    """)) {
                assertTrue(row.next());
                assertEquals(1, row.getInt(1), "V9 应创建旅行计划资源表");
            }

            try (ResultSet row = statement.executeQuery("""
                    SELECT COUNT(*)
                    FROM information_schema.tables
                    WHERE table_schema = DATABASE()
                      AND LOWER(table_name) = 'trip_requests'
                    """)) {
                assertTrue(row.next());
                assertEquals(1, row.getInt(1), "V13 应创建规划请求表");
            }

            try (ResultSet row = statement.executeQuery("""
                    SELECT COUNT(*)
                    FROM information_schema.columns
                    WHERE table_schema = DATABASE()
                      AND LOWER(table_name) = 'trip_requests'
                      AND LOWER(column_name) IN ('conversation_id', 'request_json', 'parsed_at')
                    """)) {
                assertTrue(row.next());
                assertEquals(3, row.getInt(1), "trip_requests 应保存会话、请求原文与解析时间");
            }

            try (ResultSet row = statement.executeQuery("""
                    SELECT COUNT(*)
                    FROM information_schema.tables
                    WHERE table_schema = DATABASE()
                      AND LOWER(table_name) IN (
                          'user_events', 'user_interest_features', 'user_profiles'
                      )
                    """)) {
                assertTrue(row.next());
                assertEquals(3, row.getInt(1), "V21 应创建埋点流水、实时特征与画像快照三张表");
            }

            try (ResultSet row = statement.executeQuery("""
                    SELECT COUNT(*)
                    FROM information_schema.columns
                    WHERE table_schema = DATABASE()
                      AND LOWER(table_name) = 'user_interest_features'
                      AND LOWER(column_name) IN (
                          'click_count', 'like_count', 'favorite_count', 'share_count',
                          'dwell_ms', 'score'
                      )
                    """)) {
                assertTrue(row.next());
                assertEquals(6, row.getInt(1), "实时特征应保存五类行为计数与兴趣得分");
            }

            try (ResultSet row = statement.executeQuery(
                    "SELECT id, status, create_time, update_time FROM users WHERE username = 'tester'")) {
                assertTrue(row.next(), "应该能查到刚插入的用户");
                assertEquals(1L, row.getLong("id"), "自增主键应从 1 开始");
                assertEquals("ACTIVE", row.getString("status"), "状态应使用默认值");
                assertNotNull(row.getTimestamp("create_time"), "create_time 应由默认值填充");
                assertNotNull(row.getTimestamp("update_time"), "update_time 应由默认值填充");
            }

            try (ResultSet row = statement.executeQuery("""
                    SELECT COUNT(*)
                    FROM information_schema.columns
                    WHERE table_schema = DATABASE()
                      AND LOWER(table_name) = 'users'
                      AND LOWER(column_name) = 'role'
                    """)) {
                assertTrue(row.next());
                assertEquals(0, row.getInt(1), "V4 应删除旧的 users.role 字段");
            }

            try (ResultSet row = statement.executeQuery("""
                    SELECT COUNT(*)
                    FROM information_schema.columns
                    WHERE table_schema = DATABASE()
                      AND LOWER(table_name) = 'tool_calls'
                      AND LOWER(column_name) = 'request_id'
                    """)) {
                assertTrue(row.next());
                assertEquals(1, row.getInt(1), "V35 应为 tool_calls 补 request_id 列，供日志与库对账");
            }

            // V36：统一运行事件表 + agent_traces 唯一键修复 + 结构化原因列 + 运行日志权限
            try (ResultSet row = statement.executeQuery("""
                    SELECT COUNT(*)
                    FROM information_schema.tables
                    WHERE table_schema = DATABASE()
                      AND LOWER(table_name) = 'runtime_events'
                    """)) {
                assertTrue(row.next());
                assertEquals(1, row.getInt(1), "V36 应创建统一运行事件表 runtime_events");
            }

            try (ResultSet row = statement.executeQuery("""
                    SELECT COUNT(*)
                    FROM information_schema.columns
                    WHERE table_schema = DATABASE()
                      AND LOWER(table_name) = 'agent_traces'
                      AND LOWER(column_name) IN (
                          'event_id', 'seq', 'attempt', 'request_id', 'reason_code', 'error_code'
                      )
                    """)) {
                assertTrue(row.next());
                assertEquals(6, row.getInt(1), "V36 应为 agent_traces 补事件身份与原因列");
            }

            try (ResultSet row = statement.executeQuery("""
                    SELECT COUNT(*)
                    FROM information_schema.columns
                    WHERE table_schema = DATABASE()
                      AND LOWER(table_name) = 'stats_event'
                      AND LOWER(column_name) IN (
                          'reason_code', 'reason_text', 'error_code', 'event_source',
                          'fallback_action', 'run_id', 'trip_id', 'request_id', 'attempt'
                      )
                    """)) {
                assertTrue(row.next());
                assertEquals(9, row.getInt(1), "V36 应为 stats_event 补结构化降级原因列");
            }

            try (ResultSet row = statement.executeQuery("""
                    SELECT COUNT(*)
                    FROM information_schema.statistics
                    WHERE index_schema = DATABASE()
                      AND LOWER(table_name) = 'agent_traces'
                      AND LOWER(index_name) = 'uk_trace_run_agent'
                    """)) {
                assertTrue(row.next());
                assertEquals(0, row.getInt(1), "V36 应删除会吞掉同轮重复工具调用的旧唯一键");
            }

            try (ResultSet row = statement.executeQuery("""
                    SELECT COUNT(*)
                    FROM information_schema.statistics
                    WHERE index_schema = DATABASE()
                      AND LOWER(table_name) = 'agent_traces'
                      AND LOWER(index_name) = 'uk_trace_event_id'
                    """)) {
                assertTrue(row.next());
                assertEquals(1, row.getInt(1), "V36 应按 event_id 建唯一索引做幂等去重");
            }

            try (ResultSet row = statement.executeQuery("""
                    SELECT COUNT(*) FROM sys_permission
                    WHERE code IN ('runtime.log.read', 'runtime.log.detail', 'runtime.replay')
                    """)) {
                assertTrue(row.next());
                assertEquals(3, row.getInt(1), "V36 应初始化三个运行日志权限点");
            }

            try (ResultSet row = statement.executeQuery("""
                    SELECT COUNT(*)
                    FROM sys_role_permission rp
                    JOIN sys_role r ON r.id = rp.role_id
                    JOIN sys_permission p ON p.id = rp.permission_id
                    WHERE r.code IN ('ADMIN', 'SUPER_ADMIN')
                      AND p.code IN ('runtime.log.read', 'runtime.log.detail', 'runtime.replay')
                    """)) {
                assertTrue(row.next());
                assertEquals(6, row.getInt(1), "V36 应把三个运行日志权限授予 ADMIN 与 SUPER_ADMIN");
            }

            statement.executeUpdate("""
                    INSERT INTO user_preferences (user_id, forbidden_list)
                    VALUES (1, '["不购物"]')
                    """);

            statement.executeUpdate("""
                    INSERT INTO sys_auth_audit_log (
                        operator_id, operator_name, target_type, target_id,
                        action, before_value, after_value, client_ip
                    )
                    VALUES (1, 'tester', 'ROLE', 1, 'ROLE_PERMISSIONS_UPDATE',
                            '{"permissionIds":[]}', '{"permissionIds":[1]}', '127.0.0.1')
                    """);

            try (ResultSet row = statement.executeQuery(
                    "SELECT COUNT(*) FROM sys_auth_audit_log WHERE action = 'ROLE_PERMISSIONS_UPDATE'")) {
                assertTrue(row.next());
                assertEquals(1, row.getInt(1), "V7 应创建授权审计表");
            }

            statement.executeUpdate("DELETE FROM users WHERE id = 1");

            try (ResultSet row = statement.executeQuery("SELECT COUNT(*) FROM user_preferences")) {
                assertTrue(row.next());
                assertEquals(0, row.getInt(1), "删除用户时应级联删除长期偏好");
            }
        }
    }

    @Test
    @DisplayName("通用与 MySQL 专属迁移版本不能重复")
    void migrationVersionsAreUniqueAcrossLocations() throws Exception {
        Set<String> base = migrationVersions("/db/migration");
        Set<String> mysql = migrationVersions("/db/migration-mysql");
        Set<String> duplicates = new HashSet<>(base);
        duplicates.retainAll(mysql);

        assertTrue(duplicates.isEmpty(), "通用与 MySQL 迁移版本重复: " + duplicates);
    }

    private static Set<String> migrationVersions(String resource) throws IOException, URISyntaxException {
        Path directory = Path.of(DatabaseMigrationTest.class.getResource(resource).toURI());
        try (Stream<Path> files = Files.list(directory)) {
            return files.map(path -> path.getFileName().toString())
                    .filter(name -> MIGRATION_FILE.matcher(name).matches())
                    .map(name -> name.substring(1, name.indexOf("__")))
                    .collect(Collectors.toSet());
        }
    }

    @Test
    @DisplayName("已有旧用户时拒绝生成不可信的登录凭据")
    void migrationRejectsLegacyUsersWithoutAccountData() throws Exception {
        String url = freshDatabase("migration_guard_test");
        Flyway.configure()
                .dataSource(url, USER, PASSWORD)
                .locations(LOCATIONS)
                .target("1")
                .load()
                .migrate();

        try (Connection connection = DriverManager.getConnection(url, USER, PASSWORD);
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO users (phone, nickname) VALUES ('13800000000', 'legacy')");
        }

        Flyway v2 = Flyway.configure()
                .dataSource(url, USER, PASSWORD)
                .locations(LOCATIONS)
                .target("2")
                .load();
        assertThrows(FlywayException.class, v2::migrate, "存在旧用户时必须阻止自动迁移");
    }

    @Test
    @DisplayName("V3 将已有管理员迁移到最小 RBAC 并保留超级管理员入口")
    void rbacMigrationBootstrapsExistingAdmin() throws Exception {
        String url = freshDatabase("migration_rbac_admin_test");
        Flyway.configure()
                .dataSource(url, USER, PASSWORD)
                .locations(LOCATIONS)
                .target("2")
                .load()
                .migrate();

        try (Connection connection = DriverManager.getConnection(url, USER, PASSWORD);
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    INSERT INTO users (username, email, password_hash, role, status, nickname)
                    VALUES ('legacy_admin', 'legacy-admin@example.com', '$2a$10$placeholder',
                            'ADMIN', 'ACTIVE', 'legacy admin')
                    """);
        }

        Flyway.configure()
                .dataSource(url, USER, PASSWORD)
                .locations(LOCATIONS)
                .load()
                .migrate();

        try (Connection connection = DriverManager.getConnection(url, USER, PASSWORD);
             Statement statement = connection.createStatement();
             ResultSet row = statement.executeQuery("""
                     SELECT COUNT(*)
                     FROM sys_user_role ur
                     JOIN sys_role r ON r.id = ur.role_id
                     JOIN users u ON u.id = ur.user_id
                     WHERE u.username = 'legacy_admin'
                       AND r.code IN ('ADMIN', 'SUPER_ADMIN')
                     """)) {
            assertTrue(row.next());
            assertEquals(2, row.getInt(1), "旧管理员应同时拥有 ADMIN 与 SUPER_ADMIN");
        }
    }

    @Test
    @DisplayName("V9 将升级前的已有用户归入总部")
    void departmentMigrationAssignsExistingUsersToHeadquarters() throws Exception {
        String url = freshDatabase("migration_department_test");
        Flyway.configure()
                .dataSource(url, USER, PASSWORD)
                .locations(LOCATIONS)
                .target("8")
                .load()
                .migrate();

        try (Connection connection = DriverManager.getConnection(url, USER, PASSWORD);
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    INSERT INTO users (username, email, password_hash, nickname)
                    VALUES ('before_v9', 'before-v9@example.com',
                            '$2a$10$placeholder', 'before v9')
                    """);
        }

        Flyway.configure()
                .dataSource(url, USER, PASSWORD)
                .locations(LOCATIONS)
                .load()
                .migrate();

        try (Connection connection = DriverManager.getConnection(url, USER, PASSWORD);
             Statement statement = connection.createStatement();
             ResultSet row = statement.executeQuery("""
                     SELECT COUNT(*)
                     FROM sys_user_department ud
                     JOIN sys_department d ON d.id = ud.department_id
                     JOIN users u ON u.id = ud.user_id
                     WHERE u.username = 'before_v9'
                       AND d.code = 'HEADQUARTERS'
                     """)) {
            assertTrue(row.next());
            assertEquals(1, row.getInt(1), "升级前的用户应归属总部");
        }
    }
}
