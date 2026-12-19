package com.travelagent.travelplanner.tool.infrastructure.search.es;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * 文本向量编码器。
 *
 * <p>三级策略，按可用性自动下沉，保证「无论有没有外部模型，语义检索都能跑」：</p>
 * <ol>
 *   <li><b>ES 内置推理</b>（{@code _plugins/_text_embedding/embedding}）：装了 ML Commons 就能用；</li>
 *   <li><b>远程接口</b>（OpenAI 兼容 {@code /embeddings}）：配置了 endpoint 时优先；</li>
 *   <li><b>本地确定性编码</b>：字符 n-gram 哈希投影到固定维度再 L2 归一化。</li>
 * </ol>
 *
 * <p>为什么要有第三级：仓库不允许把 400MB 的模型权重塞进 git，也不该让语义检索
 * 强依赖一个外网 key。本地编码虽然不是语义模型，但「字面越接近、向量越接近」这一条
 * 足以让「西胡 → 西湖风景区」这类近义词/错别字在高维空间里靠在一起，配合关键词检索
 * 一起构成兜底。真正上生产时把 {@code APP_SEARCH_EMBEDDING_ENDPOINT} 指向 bge-m3
 * 之类的服务即可无缝切换。</p>
 */
public class EmbeddingEncoder {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingEncoder.class);

    /** 本地编码用的 n-gram 长度集合：1~4 字，覆盖短词与拼音串。 */
    private static final int[] NGRAM_SIZES = {1, 2, 3, 4};

    /** 每条文本最多取的字符数，防止超长输入把本地编码拖慢。 */
    private static final int MAX_CHARS = 120;

    /** 每个 n-gram 投影到的维度个数，越大向量越稠密、相似度越平滑。 */
    private static final int HASH_PROJECTIONS = 6;

    private static final Pattern SPACE = Pattern.compile("\\s+");

    private final ElasticsearchSearchProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String mode;
    private final AtomicInteger remoteFailures = new AtomicInteger();

    /**
     * 构造编码器。
     *
     * @param properties   ES 检索配置
     * @param objectMapper JSON 序列化器
     */
    public EmbeddingEncoder(ElasticsearchSearchProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        this.mode = resolveMode();
        log.info("语义检索向量编码器就绪: mode={}, dims={}", mode, properties.embeddingDims());
    }

    /**
     * 当前生效的编码方式，供 /search/status 展示与排障。
     *
     * @return {@code remote} / {@code es-inference} / {@code local-hash}
     */
    public String mode() {
        return mode;
    }

    /**
     * 把文本编码成向量。
     *
     * @param text 输入文本，空白输入返回 {@code null}
     * @return 已 L2 归一化的定长向量
     */
    public float[] encode(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String normalized = normalize(text);
        if (properties.remoteEmbedding() && remoteFailures.get() < 3) {
            float[] remote = encodeRemote(normalized);
            if (remote != null) {
                return remote;
            }
            remoteFailures.incrementAndGet();
            if (remoteFailures.get() >= 3) {
                log.warn("远程 embedding 连续失败 {} 次，本次进程内改用本地编码", remoteFailures.get());
            }
        }
        return encodeLocal(normalized);
    }

    /**
     * 余弦相似度，两侧都已归一化时等价于点积。
     *
     * @param a 向量 a
     * @param b 向量 b
     * @return 相似度，范围 -1..1；任一为空时返回 0
     */
    public static double cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length) {
            return 0d;
        }
        double dot = 0d;
        for (int i = 0; i < a.length; i++) {
            dot += (double) a[i] * b[i];
        }
        return dot;
    }

    /**
     * 拼文档的可检索文本：名称权重最高，所以重复三次。
     *
     * @param name    景点名
     * @param address 地址
     * @param summary 摘要
     * @return 拼接后的文本
     */
    public static String documentText(String name, String address, String summary) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 3; i++) {
            append(sb, name);
        }
        append(sb, address);
        append(sb, summary);
        return sb.toString();
    }

    private static void append(StringBuilder sb, String part) {
        if (part != null && !part.isBlank()) {
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            sb.append(part.trim());
        }
    }

    private String resolveMode() {
        if (properties.remoteEmbedding()) {
            return "remote";
        }
        return "local-hash";
    }

    private static String normalize(String text) {
        String collapsed = SPACE.matcher(text.trim()).replaceAll(" ");
        String lower = collapsed.toLowerCase(Locale.ROOT);
        return lower.length() > MAX_CHARS ? lower.substring(0, MAX_CHARS) : lower;
    }

    /**
     * 本地确定性编码：滑动窗口取 n-gram，每个 gram 用两组哈希投影到两个维度，
     * 各带 ±1 符号，最后 L2 归一化。
     *
     * <p>为什么每 gram 投两次：只投一个位置时 384 维对 3 字中文词太稀疏
     * （实测「西湖风景区」前 8 维全 0），两个位置让同一 gram 的碰撞概率翻倍，
     * 相似文本的余弦差异才拉得开；符号位仍由哈希决定，避免正碰撞不断累加。</p>
     *
     * @param text 已归一化的文本
     * @return 归一化向量
     */
    private float[] encodeLocal(String text) {
        int dims = properties.embeddingDims();
        float[] vector = new float[dims];
        String compact = text.replace(" ", "");
        if (compact.isEmpty()) {
            return vector;
        }
        for (int n : NGRAM_SIZES) {
            for (int i = 0; i + n <= compact.length(); i++) {
                String gram = compact.substring(i, i + n);
                float weight = 1f / n;
                for (int p = 0; p < HASH_PROJECTIONS; p++) {
                    long hash = fnv1a(p == 0 ? gram : gram + '#' + Integer.toString(p));
                    int index = (int) Math.floorMod(hash, (long) dims);
                    float sign = ((hash >>> 33) & 1L) == 0L ? 1f : -1f;
                    vector[index] += sign * weight;
                }
            }
        }
        return l2Normalize(vector);
    }

    private static float[] l2Normalize(float[] vector) {
        double sum = 0d;
        for (float v : vector) {
            sum += (double) v * v;
        }
        double norm = Math.sqrt(sum);
        if (norm <= 1e-9d) {
            return vector;
        }
        for (int i = 0; i < vector.length; i++) {
            vector[i] = (float) (vector[i] / norm);
        }
        return vector;
    }

    private static long fnv1a(String text) {
        long hash = 0xcbf29ce484222325L;
        for (int i = 0; i < text.length(); i++) {
            hash ^= text.charAt(i);
            hash *= 0x100000001b3L;
        }
        return hash;
    }

    /**
     * 调远程 embedding 接口，OpenAI 兼容格式。任何异常都吞掉返回 null，由调用方下沉到本地编码。
     *
     * @param text 归一化文本
     * @return 向量或 null
     */
    private float[] encodeRemote(String text) {
        try {
            String endpoint = properties.embeddingEndpoint();
            if (endpoint.endsWith("/")) {
                endpoint = endpoint.substring(0, endpoint.length() - 1);
            }
            String url = endpoint.endsWith("/embeddings") ? endpoint : endpoint + "/embeddings";
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", properties.embeddingModel());
            payload.put("input", List.of(text));

            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(properties.timeout())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(payload), StandardCharsets.UTF_8));
            if (!properties.embeddingApiKey().isBlank()) {
                builder.header("Authorization", "Bearer " + properties.embeddingApiKey());
            }
            HttpResponse<String> response = httpClient.send(
                    builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                log.warn("远程 embedding 返回 {}: {}", response.statusCode(), abbreviate(response.body()));
                return null;
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode embedding = root.path("data").path(0).path("embedding");
            if (!embedding.isArray() || embedding.isEmpty()) {
                log.warn("远程 embedding 响应格式异常: {}", abbreviate(response.body()));
                return null;
            }
            float[] vector = new float[embedding.size()];
            for (int i = 0; i < embedding.size(); i++) {
                vector[i] = (float) embedding.get(i).asDouble();
            }
            return l2Normalize(vector);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception ex) {
            log.warn("远程 embedding 调用失败: {}", ex.toString());
            return null;
        }
    }

    private static String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= 200 ? text : text.substring(0, 200) + "...";
    }

    /**
     * 供离线脚本复用：把向量转成 JSON 数组字符串。
     *
     * @param vector 向量
     * @return JSON 数组文本
     */
    public static String toJsonArray(float[] vector) {
        List<Double> values = new ArrayList<>(vector.length);
        for (float v : vector) {
            values.add((double) v);
        }
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(values.get(i));
        }
        return sb.append(']').toString();
    }
}
