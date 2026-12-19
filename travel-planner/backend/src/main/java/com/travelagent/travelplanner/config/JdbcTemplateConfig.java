package com.travelagent.travelplanner.config;

import javax.sql.DataSource;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

/** 业务库 JdbcTemplate，也是知识图谱使用的唯一 JdbcTemplate。 */
@Configuration
public class JdbcTemplateConfig {

    /**
     * 业务库 JdbcTemplate。
     *
     * @param dataSource 业务库数据源
     * @return 主 JdbcTemplate
     */
    @Bean
    @Primary
    public JdbcTemplate jdbcTemplate(DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }
}
