package com.travelagent.travelplanner.tool.infrastructure.search.jdbc;

import com.travelagent.travelplanner.tool.application.SearchFacade;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import javax.sql.DataSource;

/**
 * 全国 5A 景区检索库的装配。
 *
 * <p>装配优先级：</p>
 * <ol>
 *   <li>{@code app.search.es.enabled=true} → ES 实现（{@code tool.infrastructure.search.es}
 *       里的 {@code ElasticsearchSearchFacade}）成为唯一候选，本类整组 Bean 不再创建；</li>
 *   <li>否则 → {@link JdbcTravelSearchFacade}，直读 MySQL 独立库
 *       {@code sc_national_5a}（FULLTEXT ngram + 拼音字段）。</li>
 * </ol>
 *
 * <p>ES 开启时本配置整体不加载。MySQL 实现无条件注册并标记为 {@code @Primary}，避免兜底
 * {@link com.travelagent.travelplanner.tool.infrastructure.search.es.NoopSearchFacade}
 * 因配置类注册顺序先被创建后，反而让真正的检索实现被条件跳过。</p>
 */
@Configuration
@EnableConfigurationProperties(TourismSearchProperties.class)
@ConditionalOnProperty(
        prefix = "app.search.es",
        name = "enabled",
        havingValue = "false",
        matchIfMissing = true)
public class TourismSearchConfiguration {

    /**
     * 基于 5A 景区库的检索实现。
     *
     * @param properties 表名等配置
     * @param dataSource 主数据源
     * @return 检索实现
     */
    @Bean
    @Primary
    public SearchFacade tourismSearchFacade(TourismSearchProperties properties, DataSource dataSource) {
        return new JdbcTravelSearchFacade(properties, dataSource);
    }
}

