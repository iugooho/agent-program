package com.travelagent.travelplanner.itinerary.infrastructure.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.travelagent.travelplanner.itinerary.domain.TripRequest;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * 演示景点库与城市名归一。
 *
 * <p>景点不再写死在 Java 里：优先读工作目录下的 {@code data/demo-attractions.json}，
 * 没有才用打包在 classpath 里的同名文件。加一个城市只需在 JSON 里加一行，不用改代码。</p>
 *
 * <p>同一份文件还有 {@code provinceAliases}：把「四川」这类省份名映射到代表城市，
 * 避免用户写省份时生成「四川 3 日计划 + 城市地标」这种空行程。</p>
 */
@Component
public class DemoAttractionCatalog {

    private static final Logger log = LoggerFactory.getLogger(DemoAttractionCatalog.class);

    /** 运行时可覆盖的外部文件，放在 backend/data 下。 */
    private static final Path EXTERNAL_FILE = Path.of("data", "demo-attractions.json");

    /** 内置默认文件。 */
    private static final String CLASSPATH_FILE = "data/demo-attractions.json";

    /** 完全没收录的城市用的兜底景点名。 */
    private static final List<String> GENERIC = List.of("城市地标", "城市博物馆", "老城区", "城市公园");

    private final Map<String, List<String>> cities;
    private final Map<String, String> provinceAliases;

    /**
     * 创建景点库，启动时读一次。
     *
     * @param objectMapper JSON 解析器
     */
    public DemoAttractionCatalog(ObjectMapper objectMapper) {
        JsonNode root = read(objectMapper);
        this.cities = readCities(root);
        this.provinceAliases = readAliases(root);
        log.info("演示景点库已加载：{} 个城市、{} 个省份别名（来源：{}）",
                cities.size(), provinceAliases.size(), source());
    }

    /**
     * 取某城市的演示景点名；没收录时返回通用占位名。
     *
     * @param city 城市名
     * @return 景点名列表
     */
    public List<String> attractions(String city) {
        String normalized = normalizeCity(city);
        List<String> names = cities.get(normalized);
        return names == null || names.isEmpty() ? GENERIC : names;
    }

    /**
     * 是否收录了这个城市（用于判断要不要提示「用的是演示数据」）。
     *
     * @param city 城市名
     * @return true 表示有具体景点名
     */
    public boolean knows(String city) {
        return cities.containsKey(normalizeCity(city));
    }

    /**
     * 城市名归一：去空格、去「市/省/自治区」后缀，再把省份映射成代表城市。
     *
     * @param raw 用户输入或模型给出的地名
     * @return 标准城市名；无法识别时原样返回
     */
    public String normalizeCity(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.replaceAll("\\s+", "").strip();
        if (value.isEmpty()) {
            return value;
        }
        value = value.replaceAll("(特别行政区|维吾尔自治区|壮族自治区|回族自治区|自治区|省|市)$", "");
        if (cities.containsKey(value)) {
            return value;
        }
        String alias = provinceAliases.get(value);
        return alias == null ? value : alias;
    }

    /**
     * 把请求里的出发地和目的地都归一成标准城市名。
     *
     * @param request 原始请求
     * @return 归一后的请求
     */
    public TripRequest normalize(TripRequest request) {
        List<String> destinations = request.destinations().stream()
                .map(this::normalizeCity)
                .filter(city -> !city.isBlank())
                .distinct()
                .toList();
        return new TripRequest(
                normalizeCity(request.departureCity()),
                destinations.isEmpty() ? request.destinations() : destinations,
                request.startDate(),
                request.days(),
                request.travelers(),
                request.budget(),
                request.travelStyles(),
                request.transportPreference(),
                request.foodPreferences(),
                request.forbiddenItems(),
                request.accommodationPreferences());
    }

    private JsonNode read(ObjectMapper objectMapper) {
        try {
            if (Files.isRegularFile(EXTERNAL_FILE)) {
                return objectMapper.readTree(Files.readString(EXTERNAL_FILE));
            }
            try (InputStream stream = new ClassPathResource(CLASSPATH_FILE).getInputStream()) {
                return objectMapper.readTree(stream);
            }
        } catch (IOException exception) {
            throw new IllegalStateException("演示景点库读取失败：" + EXTERNAL_FILE, exception);
        }
    }

    private Map<String, List<String>> readCities(JsonNode root) {
        JsonNode node = root.path("cities");
        Map<String, List<String>> result = new LinkedHashMap<>();
        if (!node.isObject()) {
            return result;
        }
        node.properties().forEach(entry -> {
            List<String> names = new ArrayList<>();
            entry.getValue().forEach(item -> names.add(item.asText()));
            if (!names.isEmpty()) {
                result.put(entry.getKey(), List.copyOf(names));
            }
        });
        return Map.copyOf(result);
    }

    private Map<String, String> readAliases(JsonNode root) {
        JsonNode node = root.path("provinceAliases");
        Map<String, String> result = new LinkedHashMap<>();
        if (!node.isObject()) {
            return result;
        }
        node.properties().forEach(entry -> result.put(entry.getKey(), entry.getValue().asText()));
        return Map.copyOf(result);
    }

    private String source() {
        return Files.isRegularFile(EXTERNAL_FILE) ? EXTERNAL_FILE.toAbsolutePath().toString() : "classpath:" + CLASSPATH_FILE;
    }

    /**
     * 当前收录的城市名，方便排查配置。
     *
     * @return 城市名集合
     */
    public Set<String> knownCities() {
        return new LinkedHashSet<>(cities.keySet());
    }
}
