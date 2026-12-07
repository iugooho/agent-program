package com.travelagent.travelplanner.tool.infrastructure.search.jdbc;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 全国 5A 景区检索库配置。
 *
 * @param table 景区表名，默认 {@code scenic_spot}
 * @param schema 库名，默认 {@code sc_national_5a}
 */
@ConfigurationProperties(prefix = "app.search.tourism")
public record TourismSearchProperties(String table, String schema) {

    /** 默认值归一化。 */
    public TourismSearchProperties {
        table = (table == null || table.isBlank()) ? "scenic_spot" : table.trim();
        schema = (schema == null || schema.isBlank()) ? "sc_national_5a" : schema.trim();
    }
}
