package com.travelagent.travelplanner.auth.infrastructure.cache;

import com.travelagent.travelplanner.auth.config.AuthProperties;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import javax.net.ssl.SSLSocketFactory;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 认证模块使用的轻量 RESP 客户端。
 *
 * <p>项目当前只依赖 Spring Boot 基础组件；这里直接使用 Redis RESP 协议完成验证码和会话撤销所需的
 * GET、SET、DEL 和 EVAL。</p>
 *
 * <p>连接复用：早期实现是「一条命令一条 TCP」，每个 /api 请求至少两次 Redis 调用（限流 + 会话撤销），
 * 2000 个请求就会建 4000 多条连接、留下同样数量的 TIME_WAIT。这里维护一个很小的空闲连接池，
 * 认证只在新建连接时做一次；池里的连接被服务端 timeout 回收时，命令会自动换一条新连接重试一次。</p>
 */
@Component
@ConditionalOnProperty(name = "app.auth.redis.enabled", havingValue = "true")
public class SimpleRedisClient {

    /** 空闲连接上限：单机认证场景 8 条足够，多余的直接关闭，避免把 Redis 的 maxclients 吃掉。 */
    private static final int MAX_IDLE_CONNECTIONS = 8;

    /** 空闲连接池，取出后由单线程独占使用，应答读完再放回。 */
    private final Deque<Socket> idleConnections = new ArrayDeque<>();

    private final AuthProperties.Redis properties;

    /**
     * 创建客户端。
     *
     * @param authProperties 认证配置
     */
    public SimpleRedisClient(AuthProperties authProperties) {
        this.properties = authProperties.redis();
        if (properties == null || properties.host() == null || properties.host().isBlank()) {
            throw new IllegalStateException("app.auth.redis.host 必须配置");
        }
        if (properties.port() < 1 || properties.port() > 65_535) {
            throw new IllegalStateException("app.auth.redis.port 必须在 1 到 65535 之间");
        }
        if (properties.database() < 0) {
            throw new IllegalStateException("app.auth.redis.database 不能小于 0");
        }
        if (properties.timeout() != null && (properties.timeout().isZero() || properties.timeout().isNegative())) {
            throw new IllegalStateException("app.auth.redis.timeout 必须大于 0");
        }
    }

    /**
     * 检查 Redis 连接和认证是否可用。
     */
    public void ping() {
        Object result = execute("PING");
        if (!"PONG".equals(result)) {
            throw new IllegalStateException("Redis PING 响应异常");
        }
    }

    /**
     * SET key value EX ttl NX。
     *
     * @param key 键
     * @param value 值
     * @param ttl 有效期
     * @return true 表示设置成功
     */
    public boolean setIfAbsent(String key, String value, Duration ttl) {
        Object result = execute(
                "SET", key, value, "EX", Long.toString(seconds(ttl)), "NX");
        return "OK".equals(result);
    }

    /**
     * SET key value EX ttl。
     *
     * @param key 键
     * @param value 值
     * @param ttl 有效期
     */
    public void set(String key, String value, Duration ttl) {
        execute("SET", key, value, "EX", Long.toString(seconds(ttl)));
    }

    /**
     * 是否存在。
     *
     * @param key 键
     * @return true 表示存在
     */
    public boolean exists(String key) {
        return ((Long) execute("EXISTS", key)) > 0;
    }

    /**
     * 读取字符串值。
     *
     * @param key 键
     * @return 值，不存在时返回 null
     */
    public String get(String key) {
        return (String) execute("GET", key);
    }

    /**
     * 比较并删除。
     *
     * @param key 键
     * @param expected 期待值
     * @return true 表示匹配并删除
     */
    public boolean compareAndDelete(String key, String expected) {
        String script = "local v=redis.call('GET',KEYS[1]);"
                + "if v==ARGV[1] then redis.call('DEL',KEYS[1]);return 1 else return 0 end";
        return ((Long) execute("EVAL", script, "1", key, expected)) > 0;
    }

    /**
     * 原子递增计数器，并在第一次创建时设置过期时间。
     *
     * @param key 键
     * @param ttl 有效期
     * @return 递增后的值
     */
    public long incrementAndExpire(String key, Duration ttl) {
        String script = "local n=redis.call('INCR',KEYS[1]);"
                + "if n==1 then redis.call('PEXPIRE',KEYS[1],ARGV[1]) end;"
                + "return n";
        return (Long) execute("EVAL", script, "1", key, Long.toString(ttl.toMillis()));
    }

    /**
     * 删除键。
     *
     * @param key 键
     */
    public void delete(String key) {
        execute("DEL", key);
    }

    /**
     * 自增并返回结果，不设过期时间。
     *
     * <p>RBAC 的权限版本号用它做单调递增，调用方自己决定何时重置。</p>
     *
     * @param key 键
     * @return 自增后的值
     */
    public long increment(String key) {
        return (Long) execute("INCR", key);
    }

    /**
     * 数一数匹配某个模式的键有多少个。
     *
     * <p>用 SCAN 而不是 KEYS：KEYS 在大库上会阻塞整个 Redis，SCAN 一次只扫一小批。
     * 这里只用来统计在线用户（键的数量在个位数到几十之间），所以不限总数、扫到游标归零为止。</p>
     *
     * @param pattern 键模式，例如 {@code travel:online:user:*}
     * @return 匹配的键数量
     */
    public int countKeys(String pattern) {
        int total = 0;
        String cursor = "0";
        int rounds = 0;
        do {
            Object[] reply = (Object[]) execute("SCAN", cursor, "MATCH", pattern, "COUNT", "200");
            cursor = reply[0] == null ? "0" : reply[0].toString();
            Object[] keys = (Object[]) reply[1];
            total += keys == null ? 0 : keys.length;
            rounds++;
            // 业务上限兜底：在线用户不会上千，扫 50 轮还没结束就按已扫到的算
        } while (!"0".equals(cursor) && rounds < 50);
        return total;
    }

    /**
     * 执行一条命令：优先用池里的连接，连接被服务端回收时换新连接重试一次。
     *
     * @param command RESP 命令
     * @return 应答
     */
    private Object execute(String... command) {
        RuntimeException lastFailure = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            Socket socket = attempt == 0 ? pollIdle() : null;
            boolean reused = socket != null;
            if (socket == null) {
                try {
                    socket = openSocket(timeoutMillis());
                } catch (IOException exception) {
                    throw new IllegalStateException("Redis 连接失败", exception);
                }
            }
            try {
                Object result = doExecute(socket, !reused, command);
                offerIdle(socket);
                return result;
            } catch (IOException exception) {
                // 池里的空闲连接可能已被 Redis 的 timeout 回收，丢掉重连一次
                closeQuietly(socket);
                lastFailure = new IllegalStateException("Redis 命令执行失败", exception);
            } catch (IllegalStateException redisError) {
                // RESP '-' 是服务端返回的业务错误，连接本身还是可用的
                offerIdle(socket);
                throw redisError;
            }
        }
        throw lastFailure == null ? new IllegalStateException("Redis 命令执行失败") : lastFailure;
    }

    private Object doExecute(Socket socket, boolean freshConnection, String... command) throws IOException {
        socket.setSoTimeout(timeoutMillis());
        InputStream input = new BufferedInputStream(socket.getInputStream());
        OutputStream output = new BufferedOutputStream(socket.getOutputStream());
        if (freshConnection) {
            authenticate(input, output);
        }
        writeCommand(output, command);
        output.flush();
        return readReply(input);
    }

    private Socket pollIdle() {
        synchronized (idleConnections) {
            while (!idleConnections.isEmpty()) {
                Socket socket = idleConnections.pollFirst();
                if (socket != null && !socket.isClosed()) {
                    return socket;
                }
            }
            return null;
        }
    }

    private void offerIdle(Socket socket) {
        if (socket == null || socket.isClosed()) {
            return;
        }
        synchronized (idleConnections) {
            if (idleConnections.size() < MAX_IDLE_CONNECTIONS) {
                idleConnections.offerFirst(socket);
                return;
            }
        }
        closeQuietly(socket);
    }

    private void closeQuietly(Socket socket) {
        if (socket == null) {
            return;
        }
        try {
            socket.close();
        } catch (IOException ignored) {
            // 关闭失败没有补救动作
        }
    }

    /** 容器关闭时释放池里的连接，避免进程退出前留下一批半开连接。 */
    @PreDestroy
    public void closeIdleConnections() {
        synchronized (idleConnections) {
            while (!idleConnections.isEmpty()) {
                closeQuietly(idleConnections.pollFirst());
            }
        }
    }

    private Socket openSocket(int timeoutMillis) throws IOException {
        Socket socket;
        if (properties.ssl()) {
            socket = SSLSocketFactory.getDefault().createSocket();
        } else {
            socket = new Socket();
        }
        socket.connect(new InetSocketAddress(properties.host(), properties.port()), timeoutMillis);
        socket.setKeepAlive(true);
        socket.setTcpNoDelay(true);
        return socket;
    }

    private void authenticate(InputStream input, OutputStream output) throws IOException {
        if (properties.password() != null && !properties.password().isBlank()) {
            writeCommand(output, new String[] {"AUTH", properties.password()});
            output.flush();
            readReply(input);
        }
        if (properties.database() > 0) {
            writeCommand(output, new String[] {"SELECT", Integer.toString(properties.database())});
            output.flush();
            readReply(input);
        }
    }

    private void writeCommand(OutputStream output, String... parts) throws IOException {
        output.write(("*" + parts.length + "\r\n").getBytes(StandardCharsets.UTF_8));
        for (String part : parts) {
            byte[] bytes = part.getBytes(StandardCharsets.UTF_8);
            output.write(("$" + bytes.length + "\r\n").getBytes(StandardCharsets.UTF_8));
            output.write(bytes);
            output.write("\r\n".getBytes(StandardCharsets.UTF_8));
        }
    }

    private Object readReply(InputStream input) throws IOException {
        int prefix = input.read();
        if (prefix < 0) {
            throw new EOFException("Redis 连接提前关闭");
        }
        return switch (prefix) {
            case '+' -> readLine(input);
            case '-' -> throw new IllegalStateException("Redis 返回错误: " + readLine(input));
            case ':' -> Long.parseLong(readLine(input));
            case '$' -> readBulkString(input);
            case '*' -> readArray(input);
            default -> throw new IOException("未知 Redis 响应类型: " + (char) prefix);
        };
    }

    private String readBulkString(InputStream input) throws IOException {
        int length = Integer.parseInt(readLine(input));
        if (length < 0) {
            return null;
        }
        byte[] bytes = input.readNBytes(length);
        if (bytes.length != length) {
            throw new EOFException("Redis bulk string 不完整");
        }
        if (input.read() != '\r' || input.read() != '\n') {
            throw new IOException("Redis bulk string 缺少 CRLF");
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private Object[] readArray(InputStream input) throws IOException {
        int length = Integer.parseInt(readLine(input));
        if (length < 0) {
            return new Object[0];
        }
        Object[] values = new Object[length];
        for (int index = 0; index < length; index++) {
            values[index] = readReply(input);
        }
        return values;
    }

    private String readLine(InputStream input) throws IOException {
        StringBuilder value = new StringBuilder();
        int previous = -1;
        int current;
        while ((current = input.read()) >= 0) {
            if (previous == '\r' && current == '\n') {
                value.setLength(value.length() - 1);
                return value.toString();
            }
            value.append((char) current);
            previous = current;
        }
        throw new EOFException("Redis 行未结束");
    }

    private long seconds(Duration duration) {
        long millis = duration.toMillis();
        return Math.max(1, (millis + 999) / 1000);
    }

    private int timeoutMillis() {
        Duration timeout = properties.timeout();
        if (timeout == null) {
            return 2000;
        }
        long millis = Math.max(100, timeout.toMillis());
        return (int) Math.min(Integer.MAX_VALUE, millis);
    }
}
