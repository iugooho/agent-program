package com.travelagent.travelplanner.tool.infrastructure.search.es;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/**
 * Elasticsearch 检索配置。
 *
 * <p>默认关闭：{@code app.search.es.enabled=false} 时项目仍走 MySQL FULLTEXT，
 * 保证没有 ES 的环境（CI、H2 单测）可正常启动。</p>
 *
 * @param enabled     是否启用 ES
 * @param uris        ES 节点地址，多个用逗号分隔
 * @param username    用户名，空表示未开启认证
 * @param password    密码
 * @param indexPrefix 索引前缀，实际索引名形如 {@code travel_attractions}
 * @param timeout     连接与读写超时
 */
@ConfigurationProperties(prefix = "app.search.es")
public record ElasticsearchSearchProperties(
        boolean enabled,
        List<String> uris,
        String username,
        String password,
        String indexPrefix,
        Duration timeout) {

    public ElasticsearchSearchProperties {
        uris = uris == null || uris.isEmpty() ? List.of("http://localhost:9200") : List.copyOf(uris);
        indexPrefix = indexPrefix == null || indexPrefix.isBlank() ? "travel_" : indexPrefix;
        timeout = timeout == null ? Duration.ofSeconds(3) : timeout;
        username = username == null ? "" : username;
        password = password == null ? "" : password;
    }

    /** 景点索引名。 */
    public String attractionsIndex() {
        return indexPrefix + "attractions";
    }

    /** 酒店索引名。 */
    public String hotelsIndex() {
        return indexPrefix + "hotels";
    }
}
