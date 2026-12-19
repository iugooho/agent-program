package com.travelagent.travelplanner.tool.infrastructure.search.es;

import com.travelagent.travelplanner.common.security.OutboundUrlPolicy;
import com.travelagent.travelplanner.tool.application.SearchFacade;
import com.travelagent.travelplanner.tool.infrastructure.search.jdbc.JdbcTravelSearchFacade;
import com.travelagent.travelplanner.tool.infrastructure.search.jdbc.TourismSearchProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import javax.sql.DataSource;

/**
 * ES 检索的装配配置。
 *
 * <p>三个实现互斥：
 * ① {@code app.search.es.enabled=true} → {@link ElasticsearchSearchFacade}，外面包一层
 *    {@link ResilientSearchFacade}：ES 不可达时自动退回 MySQL 直连实现；
 * ② 否则若 MySQL 直连实现存在 → 用 {@code JdbcTravelSearchFacade}；
 * ③ 都没有 → {@link NoopSearchFacade}（返回空结果，不抛异常）。</p>
 */
@Configuration
@EnableConfigurationProperties({ElasticsearchSearchProperties.class, TourismSearchProperties.class})
public class SearchFacadeConfiguration {

    /**
     * 文本向量编码器，只在 ES + 语义检索都开启时才需要。
     *
     * <p>注意条件必须同时要求 {@code app.search.es.enabled=true}：ES 关闭时检索走 MySQL 直连，
     * 不应再创建编码器（否则启动日志会打印「向量编码器就绪」，让人误以为默认依赖向量模型）。</p>
     *
     * @param properties   配置
     * @param objectMapper Jackson
     * @return 编码器
     */
    @Bean
    @ConditionalOnProperty(prefix = "app.search.es", name = {"enabled", "semantic-enabled"}, havingValue = "true")
    public EmbeddingEncoder embeddingEncoder(
            ElasticsearchSearchProperties properties,
            com.fasterxml.jackson.databind.ObjectMapper objectMapper,
            @Value("${app.security.outbound.allow-loopback:false}") boolean allowLoopback) {
        if (properties.remoteEmbedding()) {
            OutboundUrlPolicy.requireSafeHttpUrl(properties.embeddingEndpoint(), allowLoopback);
        }
        return new EmbeddingEncoder(properties, objectMapper);
    }

    /**
     * ES 实现。
     *
     * @param properties   配置
     * @param objectMapper Jackson
     * @param encoder      语义编码器，可能不存在（semantic-enabled=false）
     * @param allowLoopback 是否允许回环地址（本地 ES 在 127.0.0.1）
     * @return ES 检索实现
     */
    @Bean
    @ConditionalOnProperty(prefix = "app.search.es", name = "enabled", havingValue = "true")
    public ElasticsearchSearchFacade elasticsearchSearchFacade(
            ElasticsearchSearchProperties properties,
            com.fasterxml.jackson.databind.ObjectMapper objectMapper,
            org.springframework.beans.factory.ObjectProvider<EmbeddingEncoder> encoder,
            @Value("${app.security.outbound.allow-loopback:false}") boolean allowLoopback) {
        for (String uri : properties.uris()) {
            OutboundUrlPolicy.requireSafeHttpUrl(uri, allowLoopback);
        }
        return new ElasticsearchSearchFacade(properties, objectMapper, encoder.getIfAvailable());
    }

    /**
     * 对外暴露的检索入口：ES 优先，ES 不可达时自动退回 MySQL 直连实现。
     *
     * <p>没有任何 ES / 向量服务时，只要 MySQL 的 5A 景区库可读，检索页仍能出结果，
     * 不会因为 ES 没起而变成空列表。</p>
     *
     * @param elasticsearchSearchFacade ES 实现
     * @param tourismProperties         5A 景区库表名配置
     * @param dataSourceProvider        主数据源；缺省时直接返回 ES 实现
     * @return 带兜底的检索入口
     */
    @Bean
    @Primary
    @ConditionalOnProperty(prefix = "app.search.es", name = "enabled", havingValue = "true")
    public SearchFacade resilientSearchFacade(
            ElasticsearchSearchFacade elasticsearchSearchFacade,
            TourismSearchProperties tourismProperties,
            ObjectProvider<DataSource> dataSourceProvider) {
        DataSource dataSource = dataSourceProvider.getIfAvailable();
        if (dataSource == null) {
            return elasticsearchSearchFacade;
        }
        return new ResilientSearchFacade(
                elasticsearchSearchFacade,
                new JdbcTravelSearchFacade(tourismProperties, dataSource));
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
