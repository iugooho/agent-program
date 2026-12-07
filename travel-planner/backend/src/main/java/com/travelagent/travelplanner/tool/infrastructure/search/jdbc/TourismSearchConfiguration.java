package com.travelagent.travelplanner.tool.infrastructure.search.jdbc;

import com.travelagent.travelplanner.tool.application.SearchFacade;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import javax.sql.DataSource;

/**
 * 全国 5A 景区检索库的装配。
 *
 * <p>这一组 Bean 用 {@link Primary} 压过 ES 实现与 Noop 实现，
 * 即无论 {@code app.search.es.enabled} 取什么值，检索都走独立库
 * {@code sc_national_5a}。ES 相关的类保留但不再被装配。</p>
 */
@Configuration
@EnableConfigurationProperties(TourismSearchProperties.class)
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
