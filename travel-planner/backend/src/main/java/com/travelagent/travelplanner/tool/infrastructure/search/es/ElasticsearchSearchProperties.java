package com.travelagent.travelplanner.tool.infrastructure.search.es;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/**
 * ES 检索配置。
 *
 * @param enabled         是否启用 ES 检索（false 时装配 MySQL 直连实现）
 * @param uris            ES 地址列表，取第一个可用
 * @param username        基本认证用户名，空则不发送
 * @param password        基本认证密码
 * @param indexPrefix     索引前缀，缺省 {@code travel_}
 * @param timeout         单次请求超时
 * @param attractionIndex 景点索引全名；空则回退 {@code indexPrefix + attractions}
 * @param semanticEnabled 是否启用语义（向量）检索
 * @param embeddingDims   向量维度，必须与索引 mapping 的 dims 一致
 * @param embeddingEndpoint 远程 embedding 接口（OpenAI 兼容 /v1/embeddings），空则用本地确定性编码
 * @param embeddingApiKey 远程 embedding 接口的密钥
 * @param embeddingModel  远程 embedding 模型名
 * @param semanticMinScore kNN 相似度下限，低于它的向量命中丢弃
 */
@ConfigurationProperties(prefix = "app.search.es")
public record ElasticsearchSearchProperties(
        boolean enabled,
        List<String> uris,
        String username,
        String password,
        String indexPrefix,
        Duration timeout,
        String attractionIndex,
        boolean semanticEnabled,
        int embeddingDims,
        String embeddingEndpoint,
        String embeddingApiKey,
        String embeddingModel,
        double semanticMinScore) {

    public static final int DEFAULT_DIMS = 384;

    public ElasticsearchSearchProperties {
        uris = uris == null || uris.isEmpty() ? List.of("http://localhost:9200") : List.copyOf(uris);
        username = username == null ? "" : username;
        password = password == null ? "" : password;
        indexPrefix = indexPrefix == null || indexPrefix.isBlank() ? "travel_" : indexPrefix;
        timeout = timeout == null ? Duration.ofSeconds(3) : timeout;
        attractionIndex = attractionIndex == null ? "" : attractionIndex.trim();
        embeddingDims = embeddingDims <= 0 ? DEFAULT_DIMS : embeddingDims;
        embeddingEndpoint = embeddingEndpoint == null ? "" : embeddingEndpoint.trim();
        embeddingApiKey = embeddingApiKey == null ? "" : embeddingApiKey.trim();
        embeddingModel = embeddingModel == null || embeddingModel.isBlank()
                ? "text-embedding-3-small" : embeddingModel.trim();
        semanticMinScore = semanticMinScore <= 0 ? 0.20d : semanticMinScore;
    }

    /** 景点索引全名。 */
    public String attractionsIndex() {
        return attractionIndex.isBlank() ? indexPrefix + "attractions" : attractionIndex;
    }

    /** 是否走远程 embedding 接口。 */
    public boolean remoteEmbedding() {
        return !embeddingEndpoint.isBlank();
    }
}
