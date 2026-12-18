package com.travelagent.travelplanner.tool.infrastructure.search.jdbc;

import com.travelagent.travelplanner.tool.application.SearchFacade;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

/** 全国 5A 景区检索库的装配：唯一实现直接读 MySQL 的 sc_national_5a（ngram 全文索引 + 拼音字段）。 */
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
    public SearchFacade tourismSearchFacade(TourismSearchProperties properties, DataSource dataSource) {
        return new JdbcTravelSearchFacade(properties, dataSource);
    }
}
