package com.travelagent.travelplanner.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 为直接运行（IDE、命令行）加载项目根目录的 {@code .env.local}。
 *
 * <p>只补充进程环境变量中不存在的键，不覆盖 IDE、终端或部署平台显式设置的变量。
 * 文件解析保持轻量，支持注释、空行、{@code export } 前缀和单双引号值。</p>
 */
public final class LocalEnvironment {

    private static final String FILE_NAME = ".env.local";
    private static final List<String> PLACEHOLDER_PREFIXES = List.of("CHANGE_ME");

    private LocalEnvironment() {
    }

    /** 读取当前目录或其上级项目目录中的本地配置，并写入进程级系统属性。 */
    public static void load() {
        Path file = findFile(Path.of("").toAbsolutePath().normalize());
        if (file == null) {
            return;
        }
        try {
            for (String raw : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                loadLine(raw);
            }
        } catch (IOException exception) {
            System.err.println("无法读取本地配置 " + FILE_NAME + ": " + exception.getMessage());
        }
    }

    private static Path findFile(Path start) {
        for (Path current = start; current != null; current = current.getParent()) {
            Path direct = current.resolve(FILE_NAME);
            if (Files.isRegularFile(direct)) {
                return direct;
            }
            Path nested = current.resolve("travel-planner").resolve(FILE_NAME);
            if (Files.isRegularFile(nested)) {
                return nested;
            }
        }
        return null;
    }

    private static void loadLine(String raw) {
        String line = raw.trim();
        if (line.isEmpty() || line.startsWith("#")) {
            return;
        }
        if (line.startsWith("export ")) {
            line = line.substring("export ".length()).stripLeading();
        }
        int separator = line.indexOf('=');
        if (separator < 1) {
            return;
        }
        String key = line.substring(0, separator).trim();
        String value = line.substring(separator + 1).trim();
        if (value.length() >= 2 && value.charAt(0) == value.charAt(value.length() - 1)
                && (value.charAt(0) == '"' || value.charAt(0) == '\'')) {
            value = value.substring(1, value.length() - 1);
        }
        if (!key.matches("[A-Za-z_][A-Za-z0-9_]*")
                || PLACEHOLDER_PREFIXES.stream().anyMatch(value::startsWith)
                || System.getenv(key) != null
                || System.getProperty(key) != null) {
            return;
        }
        // Spring 的 server.port 不能靠大写 SERVER_PORT 作为系统属性直接覆盖 yml，做一次规范映射。
        String propertyKey = "SERVER_PORT".equals(key) ? "server.port" : key;
        System.setProperty(propertyKey, value);
    }
}
