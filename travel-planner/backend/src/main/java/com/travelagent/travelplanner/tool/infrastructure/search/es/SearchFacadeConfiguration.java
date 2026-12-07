package com.travelagent.travelplanner.tool.infrastructure.search.es;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * ES 检索的装配配置。
 *
 * <p>三个实现互斥：
 * ① {@code app.search.es.enabled=true} → {@link ElasticsearchSearchFacade}；
 * ② 否则若 MySQL 直连实现存在 → 用 {@code JdbcTravelSearchFacade}；
 * ③ 都没有 → {@link NoopSearchFacade}（返回空结果，不抛异常）。</p>
 */
@Configuration
@EnableConfigurationProperties(ElasticsearchSearchProperties.class)
public class SearchFacadeConfiguration {

    /**
     * 文本向量编码器，只在语义检索开启时才需要。
     *
     * @param properties   配置
     * @param objectMapper Jackson
     * @return 编码器
     */
    @Bean
    @ConditionalOnProperty(prefix = "app.search.es", name = "semantic-enabled", havingValue = "true")
    public EmbeddingEncoder embeddingEncoder(
            ElasticsearchSearchProperties properties,
            com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
        return new EmbeddingEncoder(properties, objectMapper);
    }

    /**
     * ES 实现。
     *
     * @param properties   配置
     * @param objectMapper Jackson
     * @param encoder      语义编码器，可能不存在（semantic-enabled=false）
     * @return ES 检索实现
     */
    @Bean
    @Primary
    @ConditionalOnProperty(prefix = "app.search.es", name = "enabled", havingValue = "true")
    public ElasticsearchSearchFacade elasticsearchSearchFacade(
            ElasticsearchSearchProperties properties,
            com.fasterxml.jackson.databind.ObjectMapper objectMapper,
            org.springframework.beans.factory.ObjectProvider<EmbeddingEncoder> encoder) {
        return new ElasticsearchSearchFacade(properties, objectMapper, encoder.getIfAvailable());
    }

    /**
     * 兜底的降级实现。
     *
     * @return 空结果实现
     */
    @Bean
    @ConditionalOnMissingBean(com.travelagent.travelplanner.tool.application.SearchFacade.class)
    public NoopSearchFacade noopSearchFacade() {
        return new NoopSearchFacade();
    }
}
