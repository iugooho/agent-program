package com.travelagent.travelplanner.tool.infrastructure.search.es;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * ES 检索的装配配置。
 *
 * <p>两个实现互斥：
 * ① {@code app.search.es.enabled=true} → {@link ElasticsearchSearchFacade}；
 * ② 否则 → {@link NoopSearchFacade}（返回空结果，不抛异常）。</p>
 */
@Configuration
@EnableConfigurationProperties(ElasticsearchSearchProperties.class)
public class SearchFacadeConfiguration {

    /**
     * ES 实现。
     *
     * @param properties   配置
     * @param objectMapper Jackson
     * @return ES 检索实现
     */
    @Bean
    @ConditionalOnProperty(prefix = "app.search.es", name = "enabled", havingValue = "true")
    public ElasticsearchSearchFacade elasticsearchSearchFacade(
            ElasticsearchSearchProperties properties,
            com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
        return new ElasticsearchSearchFacade(properties, objectMapper);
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
